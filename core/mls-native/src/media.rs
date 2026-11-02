//! Owner-bound, SQLCipher-only index of deliberately retained MLS ciphertext files.
//!
//! The file on persistent disk is STILL the sealed Storage object. Original names, MIME types,
//! keys and message content remain in authenticated native history, not in the index or Room.
//! Only completed receives and server-confirmed local sends can create an index entry. Listing
//! reopens every message against the current group and pins; a directory/relay claim is not proof.

use rusqlite::{params, OptionalExtension};
use serde_json::Value;

use crate::{application::{ApplicationError, OpenedApplication}, format_uuid, MlsDeviceStore, Transaction};

pub(crate) const MEDIA_SCHEMA: &str = "
    create table mls_retained_media (
        path text primary key not null check(length(path) between 1 and 180),
        conversation_id blob not null check(length(conversation_id)=16),
        message_id blob not null check(length(message_id)=16),
        downloaded_at_us integer not null check(downloaded_at_us>0),
        saved_to_device integer not null default 0 check(saved_to_device in (0,1))
    );
    create index mls_retained_media_page on mls_retained_media(downloaded_at_us desc,path desc);
";

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RetainedMedia {
    pub path: String,
    pub conversation_id: [u8; 16],
    pub message_id: [u8; 16],
    pub downloaded_at_us: i64,
    pub saved_to_device: bool,
}

impl MlsDeviceStore {
    /// A Storage path has a client ID but not a server message ID. Resolve it ONLY from the
    /// completed/confirmed native record; an unacknowledged outbox or staged inbox is not enough.
    pub fn media_message_for_client(
        &self, conversation: [u8; 16], client: [u8; 16],
    ) -> Result<Option<OpenedApplication>, ApplicationError> {
        if conversation == [0; 16] || client == [0; 16] {
            return Err(ApplicationError::InvalidInput);
        }
        let mut statement = self.connection().prepare(
            "select message_id from mls_receive_inbox where conversation_id=?1 and client_id=?2 and completed=1
             union
             select message_id from mls_send_outbox where conversation_id=?1 and client_id=?2 and message_id is not null",
        )?;
        let ids = statement.query_map(params![conversation.as_slice(), client.as_slice()],
            |row| row.get::<_, Vec<u8>>(0))?.collect::<Result<Vec<_>, _>>()?;
        if ids.len() > 1 { return Err(ApplicationError::ReplayConflict); }
        let Some(id) = ids.first() else { return Ok(None); };
        let message_id: [u8; 16] = id.as_slice().try_into().map_err(|_| ApplicationError::CorruptState)?;
        let opened = self.application_record(conversation, message_id)?
            .ok_or(ApplicationError::CorruptState)?;
        if opened.client_id != client { return Err(ApplicationError::CorruptState); }
        Ok(Some(opened))
    }

    /// The source is compared to an EXACT source object inside the authenticated v2 message. A
    /// caller cannot index a different key, length, sender/path or an unconfirmed message. The
    /// encrypted ciphertext on disk is independently verified by the Kotlin AES-GCM/size opener.
    pub fn retain_media(
        &self, conversation: [u8; 16], message: [u8; 16], path: &str,
        source: &Value, downloaded_at_us: i64,
    ) -> Result<(), ApplicationError> {
        if downloaded_at_us <= 0 { return Err(ApplicationError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| ApplicationError::Storage)?;
        let opened = self.application_record(conversation, message)?
            .ok_or(ApplicationError::MissingOutbox)?;
        if opened.is_hidden || !media_path_is_for(&opened, path) ||
            !valid_source(source, path) || !source_in_content(&opened.content, source)
        { return Err(ApplicationError::InvalidInput); }
        let existing: Option<(Vec<u8>, Vec<u8>)> = self.connection().query_row(
            "select conversation_id,message_id from mls_retained_media where path=?1",
            params![path], |row| Ok((row.get(0)?, row.get(1)?)),
        ).optional()?;
        if existing.as_ref().is_some_and(|(conversation_id, message_id)|
            conversation_id != &conversation.to_vec() || message_id != &message.to_vec())
        { return Err(ApplicationError::ReplayConflict); }
        self.connection().execute(
            "insert into mls_retained_media(path,conversation_id,message_id,downloaded_at_us)
             values(?1,?2,?3,?4) on conflict(path) do nothing",
            params![path, conversation.as_slice(), message.as_slice(), downloaded_at_us],
        )?;
        tx.commit().map_err(|_| ApplicationError::Storage)
    }

    /// Keyset page, including locally hidden messages: delete-for-me masks chat history but
    /// deliberately does not erase the separately retained ciphertext. The storage screen can
    /// still account for/delete it; its name is read only from authenticated native history.
    pub fn retained_media_page(
        &self, before: Option<(i64, &str)>, limit: u32,
    ) -> Result<Vec<RetainedMedia>, ApplicationError> {
        if limit == 0 || limit > 100 || before.is_some_and(|(time, path)| time <= 0 || path.is_empty()) {
            return Err(ApplicationError::InvalidInput);
        }
        let (time, path) = before.map_or((None, None), |(time, path)| (Some(time), Some(path)));
        let mut statement = self.connection().prepare(
            "select path,conversation_id,message_id,downloaded_at_us,saved_to_device
             from mls_retained_media where (?1 is null or downloaded_at_us<?1 or
               (downloaded_at_us=?1 and path<?2))
             order by downloaded_at_us desc,path desc limit ?3",
        )?;
        let rows = statement.query_map(params![time, path, i64::from(limit)], |row| {
            Ok((row.get::<_, String>(0)?, row.get::<_, Vec<u8>>(1)?,
                row.get::<_, Vec<u8>>(2)?, row.get::<_, i64>(3)?, row.get::<_, i64>(4)?))
        })?.collect::<Result<Vec<_>, _>>()?;
        rows.into_iter().map(|(path, conversation, message, downloaded_at_us, saved)| {
            let conversation_id = conversation.as_slice().try_into().map_err(|_| ApplicationError::CorruptState)?;
            let message_id = message.as_slice().try_into().map_err(|_| ApplicationError::CorruptState)?;
            let opened = self.application_record(conversation_id, message_id)?
                .ok_or(ApplicationError::CorruptState)?;
            if downloaded_at_us <= 0 || !(saved == 0 || saved == 1) ||
                !media_path_is_for(&opened, &path) || !path_in_content(&opened.content, &path)
            { return Err(ApplicationError::CorruptState); }
            Ok(RetainedMedia { path, conversation_id, message_id, downloaded_at_us,
                saved_to_device: saved == 1 })
        }).collect()
    }

    pub fn forget_retained_media(&self, path: &str) -> Result<(), ApplicationError> {
        if path.is_empty() || path.len() > 180 { return Err(ApplicationError::InvalidInput); }
        self.connection().execute("delete from mls_retained_media where path=?1", params![path])?;
        Ok(())
    }

    pub fn forget_all_retained_media(&self) -> Result<(), ApplicationError> {
        self.connection().execute("delete from mls_retained_media", [])?;
        Ok(())
    }

    pub fn mark_retained_media_saved(&self, path: &str) -> Result<(), ApplicationError> {
        if path.is_empty() || path.len() > 180 { return Err(ApplicationError::InvalidInput); }
        let changed = self.connection().execute(
            "update mls_retained_media set saved_to_device=1 where path=?1", params![path],
        )?;
        if changed != 1 { return Err(ApplicationError::MissingOutbox); }
        Ok(())
    }
}

fn media_path_is_for(opened: &OpenedApplication, path: &str) -> bool {
    let prefix = format!("mls/{}/{}/{}/", format_uuid(opened.conversation_id),
        format_uuid(opened.sender_id), format_uuid(opened.client_id));
    let Some(name) = path.strip_prefix(&prefix) else { return false; };
    let Some(index) = name.strip_suffix(".bin") else { return false; };
    index.len() <= 2 && !index.is_empty() && index.bytes().all(|byte| byte.is_ascii_digit())
}

fn valid_source(source: &Value, path: &str) -> bool {
    let Some(object) = source.as_object() else { return false; };
    if object.get("path").and_then(Value::as_str) != Some(path) ||
        object.get("sizeBytes").and_then(Value::as_i64).is_none_or(|size| size <= 0 || size > 50 * 1024 * 1024) ||
        object.get("fileExtension").and_then(Value::as_str).is_none_or(|ext|
            ext.is_empty() || ext.len() > 8 || !ext.bytes().all(|b| b.is_ascii_lowercase() || b.is_ascii_digit()))
    { return false; }
    let Some(key) = object.get("key").and_then(Value::as_object) else { return false; };
    key.get("key").and_then(Value::as_str).is_some_and(|v| base64url(v, 43)) &&
        key.get("noncePrefix").and_then(Value::as_str).is_some_and(|v| base64url(v, 11)) &&
        key.get("chunkSizeBytes").and_then(Value::as_i64).is_some_and(|v| (65_536..=16_777_216).contains(&v))
}

fn base64url(value: &str, length: usize) -> bool {
    value.len() == length && value.bytes().all(|byte|
        byte.is_ascii_alphanumeric() || byte == b'_' || byte == b'-')
}

/// Only walk known attachment fields inside `content`. Do NOT search a reply quote or any other
/// untrusted nested object for a convincing-looking media source.
fn source_in_content(bytes: &[u8], source: &Value) -> bool {
    let Some(content) = parsed_content(bytes) else { return false; };
    fn visit(value: &Value, source: &Value) -> bool {
        if value == source { return true; }
        match value {
            Value::Object(map) => ["image", "images", "video", "thumbnail", "audio", "document", "art", "source"]
                .iter().any(|name| map.get(*name).is_some_and(|child| visit(child, source))),
            Value::Array(items) => items.iter().any(|item| visit(item, source)),
            _ => false,
        }
    }
    visit(&content, source)
}

fn path_in_content(bytes: &[u8], path: &str) -> bool {
    let Some(content) = parsed_content(bytes) else { return false; };
    fn visit(value: &Value, path: &str) -> bool {
        if value.get("path").and_then(Value::as_str) == Some(path) && valid_source(value, path) {
            return true;
        }
        match value {
            Value::Object(map) => ["image", "images", "video", "thumbnail", "audio", "document", "art", "source"]
                .iter().any(|name| map.get(*name).is_some_and(|child| visit(child, path))),
            Value::Array(items) => items.iter().any(|item| visit(item, path)),
            _ => false,
        }
    }
    visit(&content, path)
}

fn parsed_content(bytes: &[u8]) -> Option<Value> {
    if bytes.first() != Some(&2) { return None; }
    let json: Value = serde_json::from_slice(&bytes[1..]).ok()?;
    json.get("content").cloned()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn media_path_requires_the_authenticated_conversation_sender_and_client() {
        let opened = OpenedApplication {
            conversation_id: [1; 16], sender_id: [2; 16], client_id: [3; 16],
            message_id: [4; 16], group_id: [5; 32], epoch: 1,
            created_at_us: 1, delivery_order: Some(1), sender_device_id: "owner-device".to_owned(),
            content: vec![], is_starred: false, is_hidden: false,
            sender_was_group_admin: false,
        };
        let path = format!("mls/{}/{}/{}/0.bin", format_uuid(opened.conversation_id),
            format_uuid(opened.sender_id), format_uuid(opened.client_id));
        assert!(media_path_is_for(&opened, &path));
        assert!(!media_path_is_for(&opened, &path.replace("/0.bin", "/0.jpg")));
        assert!(!media_path_is_for(&opened, &path.replace("/0.bin", "/../../0.bin")));
        assert!(!media_path_is_for(&opened, &path.replace(&format_uuid(opened.sender_id),
            &format_uuid([9; 16]))));
    }

    #[test]
    fn exact_source_must_appear_inside_content_not_only_in_quote_or_another_key() {
        let source = json!({"path":"mls/a/b/c/0.bin", "sizeBytes":71, "fileExtension":"jpg",
            "key":{"key":"x".repeat(43), "noncePrefix":"y".repeat(11), "chunkSizeBytes":65536}});
        let content = json!({"content":{"image":{"source": source.clone()}}, "replyTo": {"source":source.clone()}});
        let bytes = [vec![2], serde_json::to_vec(&content).unwrap()].concat();
        assert!(source_in_content(&bytes, &source));
        assert!(valid_source(&source, "mls/a/b/c/0.bin"));
        assert!(!valid_source(&source, "mls/a/b/c/1.bin"));
        assert!(!valid_source(&json!({"path":"mls/a/b/c/0.bin", "sizeBytes":0,
            "fileExtension":"jpg", "key":source["key"]}), "mls/a/b/c/0.bin"));
        assert!(!source_in_content(&bytes, &json!({"path":"mls/a/b/c/1.bin"})));
        let quoted_only = json!({"content":{"body":"hello"}, "replyTo":{"source":source.clone()}});
        assert!(!source_in_content(&[vec![2], serde_json::to_vec(&quoted_only).unwrap()].concat(), &source));
        assert!(!source_in_content(&[vec![1], serde_json::to_vec(&content).unwrap()].concat(), &source));
    }
}
