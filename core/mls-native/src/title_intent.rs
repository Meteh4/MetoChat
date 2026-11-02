//! A named group's owner-bound, SQLCipher-only creation intent. The title is persisted BEFORE
//! requesting a group ID from the relay. A committed title-client ID is immutable; only an
//! exact, historically unauthorized ACK can atomically renew the pending intent with a fresh ID.
//! No title, draft, or key goes into Room or an RPC argument.

use rusqlite::{params, OptionalExtension};

use crate::{application::ApplicationError, format_uuid, MlsDeviceStore, Transaction};

pub(crate) const TITLE_INTENT_SCHEMA: &str = "
    create table mls_group_title_intent (
        conversation_id blob primary key not null check(length(conversation_id)=16),
        client_id blob not null unique check(length(client_id)=16),
        members blob not null check(length(members) between 16 and 1584 and length(members)%16=0),
        title blob not null check(length(title) between 1 and 256)
    );
";

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TitleIntentError { InvalidInput, Conflict, CorruptState, Storage }
impl From<rusqlite::Error> for TitleIntentError {
    fn from(_: rusqlite::Error) -> Self { Self::Storage }
}
impl From<ApplicationError> for TitleIntentError {
    fn from(_: ApplicationError) -> Self { Self::CorruptState }
}

#[derive(Clone, PartialEq, Eq)]
pub struct GroupTitleIntent {
    pub conversation_id: [u8; 16],
    pub client_id: [u8; 16],
    pub members: Vec<[u8; 16]>,
    pub title: String,
}
// Do not accidentally print an unsent group name in a failing assertion or native log.
impl std::fmt::Debug for GroupTitleIntent {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("GroupTitleIntent")
            .field("conversation_id", &self.conversation_id)
            .field("client_id", &self.client_id)
            .field("member_count", &self.members.len())
            .finish_non_exhaustive()
    }
}

fn v4(id: &[u8; 16]) -> bool { (id[6] & 0xf0) == 0x40 && (id[8] & 0xc0) == 0x80 }
fn valid_title(title: &str) -> bool {
    title.trim() == title && title.chars().count() <= 64 && !title.is_empty() &&
        !title.chars().any(|ch| ch.is_control()) && title.len() <= 256
}
fn members_bytes(members: &[[u8; 16]]) -> Vec<u8> {
    members.iter().flat_map(|id| id.iter().copied()).collect()
}

impl MlsDeviceStore {
    /// At most ONE pending named group per installation; a second tap with the same title and
    /// member set reuses the first reservation. A different request waits until completion,
    /// rather than creating a second unnamed group after an uncertain network result.
    pub fn reserve_group_title(
        &self, requested_id: [u8; 16], client_id: [u8; 16],
        title: &str, member_ids: &[[u8; 16]],
    ) -> Result<GroupTitleIntent, TitleIntentError> {
        if !v4(&requested_id) || !v4(&client_id) || requested_id == client_id ||
            !valid_title(title) || member_ids.is_empty() || member_ids.len() > 99 ||
            member_ids.iter().any(|id| *id == self.owner() || *id == [0; 16])
        { return Err(TitleIntentError::InvalidInput); }
        let mut sorted = member_ids.to_vec();
        sorted.sort_unstable();
        if sorted.windows(2).any(|pair| pair[0] == pair[1]) {
            return Err(TitleIntentError::InvalidInput);
        }
        let tx = Transaction::begin(self.connection()).map_err(|_| TitleIntentError::Storage)?;
        if let Some(existing) = self.pending_group_title()? {
            if existing.title != title || existing.members != sorted {
                return Err(TitleIntentError::Conflict);
            }
            tx.commit().map_err(|_| TitleIntentError::Storage)?;
            return Ok(existing);
        }
        self.connection().execute(
            "insert into mls_group_title_intent(conversation_id,client_id,members,title)
             values(?1,?2,?3,?4)",
            params![requested_id.as_slice(), client_id.as_slice(), members_bytes(&sorted),
                title.as_bytes()],
        )?;
        tx.commit().map_err(|_| TitleIntentError::Storage)?;
        Ok(GroupTitleIntent { conversation_id: requested_id, client_id, members: sorted,
            title: title.to_owned() })
    }

    /// Local private retry state only, never sent as a title to the directory or relay.
    pub fn pending_group_title(&self) -> Result<Option<GroupTitleIntent>, TitleIntentError> {
        let mut stmt = self.connection().prepare(
            "select conversation_id,client_id,members,title from mls_group_title_intent limit 2")?;
        let rows = stmt.query_map([], |row| Ok((row.get::<_, Vec<u8>>(0)?,
            row.get::<_, Vec<u8>>(1)?, row.get::<_, Vec<u8>>(2)?, row.get::<_, Vec<u8>>(3)?)))?
            .collect::<Result<Vec<_>, _>>()?;
        if rows.len() > 1 { return Err(TitleIntentError::CorruptState); }
        let Some((conversation, client, members, title)) = rows.into_iter().next() else {
            return Ok(None);
        };
        let conversation_id: [u8; 16] = conversation.try_into().map_err(|_| TitleIntentError::CorruptState)?;
        let client_id: [u8; 16] = client.try_into().map_err(|_| TitleIntentError::CorruptState)?;
        let title = String::from_utf8(title).map_err(|_| TitleIntentError::CorruptState)?;
        if members.len() % 16 != 0 { return Err(TitleIntentError::CorruptState); }
        let parsed = members.chunks_exact(16).map(|bytes| {
            bytes.try_into().map_err(|_| TitleIntentError::CorruptState)
        }).collect::<Result<Vec<[u8; 16]>, _>>()?;
        if !v4(&conversation_id) || !v4(&client_id) || conversation_id == client_id ||
            !valid_title(&title) || parsed.is_empty() || parsed.len() > 99 ||
            parsed.iter().any(|id| *id == self.owner() || *id == [0; 16]) ||
            parsed.windows(2).any(|pair| pair[0] >= pair[1])
        { return Err(TitleIntentError::CorruptState); }
        Ok(Some(GroupTitleIntent { conversation_id, client_id, members: parsed, title }))
    }

    /// Retire ONLY the pending intent's client ID after its exact own title was durably ACKed
    /// with a FALSE historical admin bit. The old outbox/history and its MLS sender ratchet
    /// remain immutable. A lost reply observes the new intent on restart; without this atomic
    /// proof a changed role or an unconfirmed send must never mint a replacement ciphertext.
    pub fn renew_rejected_group_title(
        &self, conversation: [u8; 16], rejected_client: [u8; 16], new_client: [u8; 16],
    ) -> Result<GroupTitleIntent, TitleIntentError> {
        if !v4(&conversation) || !v4(&rejected_client) || !v4(&new_client) ||
            rejected_client == new_client || conversation == new_client
        { return Err(TitleIntentError::InvalidInput); }
        let tx = Transaction::begin(self.connection()).map_err(|_| TitleIntentError::Storage)?;
        let intent = self.pending_group_title()?.ok_or(TitleIntentError::Conflict)?;
        if intent.conversation_id != conversation { return Err(TitleIntentError::Conflict); }
        if intent.client_id == new_client {
            tx.commit().map_err(|_| TitleIntentError::Storage)?;
            return Ok(intent); // The earlier native transaction committed before its reply was lost.
        }
        if intent.client_id != rejected_client { return Err(TitleIntentError::Conflict); }
        let row: Option<Vec<u8>> = self.connection().query_row(
            "select message_id from mls_send_outbox where client_id=?1 and conversation_id=?2
                and message_id is not null and created_at_us is not null",
            params![rejected_client.as_slice(), conversation.as_slice()], |r| r.get(0),
        ).optional()?;
        let id = row.ok_or(TitleIntentError::Conflict)?;
        let message_id: [u8; 16] = id.try_into().map_err(|_| TitleIntentError::CorruptState)?;
        let opened = self.application_record(conversation, message_id)?
            .ok_or(TitleIntentError::CorruptState)?;
        if opened.client_id != rejected_client || opened.sender_id != self.owner() ||
            opened.sender_device_id != self.device_id() ||
            !is_exact_group_title(&opened.content, &intent)
        { return Err(TitleIntentError::CorruptState); }
        if opened.sender_was_group_admin { return Err(TitleIntentError::Conflict); }
        let used: i64 = self.connection().query_row(
            "select exists(select 1 from mls_send_outbox where client_id=?1)",
            params![new_client.as_slice()], |r| r.get(0),
        )?;
        if used != 0 { return Err(TitleIntentError::Conflict); }
        if self.connection().execute(
            "update mls_group_title_intent set client_id=?1 where conversation_id=?2 and client_id=?3",
            params![new_client.as_slice(), conversation.as_slice(), rejected_client.as_slice()],
        )? != 1 { return Err(TitleIntentError::CorruptState); }
        tx.commit().map_err(|_| TitleIntentError::Storage)?;
        Ok(GroupTitleIntent { client_id: new_client, ..intent })
    }

    /// A Kotlin success is not sufficient to erase the intent: reopen the exact committed own
    /// MLS record, require a sealed canonical title event with the reserved client ID, and only
    /// then remove the recovery data. A lost reply retries the *same* ID and ratchet outbox.
    pub fn complete_group_title(&self, conversation: [u8; 16]) -> Result<bool, TitleIntentError> {
        let tx = Transaction::begin(self.connection()).map_err(|_| TitleIntentError::Storage)?;
        let Some(intent) = self.pending_group_title()? else {
            return Ok(false);
        };
        if intent.conversation_id != conversation { return Err(TitleIntentError::Conflict); }
        let row: Option<Vec<u8>> = self.connection().query_row(
            "select message_id from mls_send_outbox where client_id=?1 and conversation_id=?2
                and message_id is not null and created_at_us is not null",
            params![intent.client_id.as_slice(), conversation.as_slice()], |r| r.get(0),
        ).optional()?;
        let Some(id) = row else { return Ok(false); };
        let message_id: [u8; 16] = id.try_into().map_err(|_| TitleIntentError::CorruptState)?;
        let opened = self.application_record(conversation, message_id)?
            .ok_or(TitleIntentError::CorruptState)?;
        if opened.client_id != intent.client_id || opened.sender_id != self.owner() ||
            opened.sender_device_id != self.device_id() ||
            !is_exact_group_title(&opened.content, &intent)
        { return Err(TitleIntentError::CorruptState); }
        // A real, exact non-admin send is not corrupted history. Keep this intent pending so
        // the caller can only rotate it after fresh authorization, never erase or retry its ID.
        if !opened.sender_was_group_admin { return Ok(false); }
        if self.connection().execute("delete from mls_group_title_intent where conversation_id=?1",
            params![conversation.as_slice()])? != 1 { return Err(TitleIntentError::CorruptState); }
        tx.commit().map_err(|_| TitleIntentError::Storage)?;
        Ok(true)
    }
}

fn is_exact_group_title(content: &[u8], intent: &GroupTitleIntent) -> bool {
    if content.first() != Some(&2) { return false; }
    let Ok(bound) = serde_json::from_slice::<serde_json::Value>(&content[1..]) else {
        return false;
    };
    let Some(object) = bound.as_object() else { return false; };
    if object.keys().any(|key| !["conversationId", "clientId", "content", "replyTo", "mentions"]
        .contains(&key.as_str())) { return false; }
    let Some(event) = bound.get("content").and_then(|value| value.as_object()) else {
        return false;
    };
    if event.len() != 2 || !event.contains_key("type") || !event.contains_key("event") {
        return false;
    }
    let Some(title_event) = event.get("event").and_then(|value| value.as_object()) else {
        return false;
    };
    if title_event.len() != 4 || !["kind", "actorName", "memberName", "newTitle"]
        .iter().all(|key| title_event.contains_key(*key)) { return false; }
    bound.get("conversationId").and_then(|v| v.as_str()) == Some(format_uuid(intent.conversation_id).as_str()) &&
    bound.get("clientId").and_then(|v| v.as_str()) == Some(format_uuid(intent.client_id).as_str()) &&
    bound.get("replyTo").is_none_or(|v| v.is_null()) &&
    bound.get("mentions").is_none_or(|v| v.as_array().is_some_and(|array| array.is_empty())) &&
    event.get("type").and_then(|v| v.as_str()) == Some("com.metoly.metochat.core.model.message.MessageContent.System") &&
    event.get("event").and_then(|v| v.get("kind")).and_then(|v| v.as_str()) == Some("TitleChanged") &&
    event.get("event").and_then(|v| v.get("newTitle")).and_then(|v| v.as_str()) == Some(intent.title.as_str()) &&
    event.get("event").and_then(|v| v.get("actorName")).and_then(|v| v.as_str()) == Some("") &&
    event.get("event").and_then(|v| v.get("memberName")).and_then(|v| v.as_str()) == Some("")
}

#[cfg(test)]
mod tests {
    use super::*;
    const OWNER: [u8; 16] = [0x11; 16];
    const KEY: [u8; 32] = [0x42; 32];
    const DEVICE: &str = "owner-phone-01";
    fn random_id(byte: u8) -> [u8; 16] {
        let mut id = [byte; 16];
        id[6] = 0x40 | (byte & 0x0f);
        id[8] = 0x80 | (byte & 0x3f);
        id
    }

    #[test]
    fn owner_bound_name_survives_restart_and_never_completes_without_committed_mls_title() {
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("title.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let conversation = random_id(0x32);
        let client = random_id(0x33);
        let peer = [0x44; 16];
        let name = "Family 💬";
        let reserved = store.reserve_group_title(conversation, client, name, &[peer]).unwrap();
        assert_eq!(reserved.title, name);
        assert_eq!(store.reserve_group_title(random_id(0x34), random_id(0x35), name, &[peer]).unwrap(), reserved,
            "a second tap cannot make a new group if the first response was uncertain");
        assert_eq!(store.reserve_group_title(random_id(0x36), random_id(0x37), "Other", &[peer]),
            Err(TitleIntentError::Conflict));
        assert_eq!(store.complete_group_title(conversation).unwrap(), false);
        drop(store);
        let ciphertext = std::fs::read(&path).unwrap();
        assert!(!ciphertext.windows(name.len()).any(|slice| slice == name.as_bytes()));
        assert!(matches!(MlsDeviceStore::open(&path, OWNER, DEVICE, &[0x43; 32]),
            Err(crate::StoreError::LockedOrCorrupt)));
        assert!(matches!(MlsDeviceStore::open(&path, [0x55; 16], DEVICE, &KEY),
            Err(crate::StoreError::WrongOwnerOrInstallation)));
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(reopened.pending_group_title().unwrap(), Some(reserved));
        assert_eq!(reopened.complete_group_title(conversation).unwrap(), false);
    }

    #[test]
    fn completion_requires_exact_canonical_bound_system_event() {
        let intent = GroupTitleIntent { conversation_id: random_id(0x32),
            client_id: random_id(0x33), members: vec![[0x44; 16]], title: "Family".into() };
        let mut envelope = serde_json::json!({
            "conversationId":format_uuid(intent.conversation_id),
            "clientId":format_uuid(intent.client_id),
            "content":{
                "type":"com.metoly.metochat.core.model.message.MessageContent.System",
                "event":{"kind":"TitleChanged","actorName":"","memberName":"","newTitle":"Family"}
            }
        });
        let sealed = |value: &serde_json::Value| {
            let mut content = vec![2u8];
            content.extend_from_slice(&serde_json::to_vec(value).unwrap());
            content
        };
        assert!(is_exact_group_title(&sealed(&envelope), &intent));
        envelope["clientId"] = serde_json::json!(format_uuid(random_id(0x35)));
        assert!(!is_exact_group_title(&sealed(&envelope), &intent));
        envelope["clientId"] = serde_json::json!(format_uuid(intent.client_id));
        envelope["replyTo"] = serde_json::json!({"text":"unrelated"});
        assert!(!is_exact_group_title(&sealed(&envelope), &intent));
        envelope["replyTo"] = serde_json::Value::Null;
        envelope["content"]["event"]["actorName"] = serde_json::json!("forged");
        assert!(!is_exact_group_title(&sealed(&envelope), &intent));
        envelope["content"]["event"]["actorName"] = serde_json::json!("");
        envelope["content"]["event"]["newTitle"] = serde_json::json!("Another");
        assert!(!is_exact_group_title(&sealed(&envelope), &intent));
    }

    #[test]
    fn v2_abi_roundtrips_one_private_intent_without_making_an_unverified_send() {
        use base64::{engine::general_purpose::STANDARD, Engine as _};
        use crate::{ffi::MlsPublicBuffer, session_ffi::{metochat_mls_v2_execute,
            metochat_mls_v2_free_private_buffer}};
        use serde_json::{json, Value};
        use std::ptr;

        fn call(store: &MlsDeviceStore, owner: [u8; 16], mut command: Value) -> (i32, Value) {
            command.as_object_mut().unwrap().insert("owner_id".into(), json!(format_uuid(owner)));
            let request = serde_json::to_vec(&command).unwrap();
            let mut result = MlsPublicBuffer { data: ptr::null_mut(), length: 0 };
            let status = unsafe { metochat_mls_v2_execute(store, request.as_ptr(), request.len(), &mut result) };
            if status != 0 {
                assert!(result.data.is_null() && result.length == 0);
                return (status, Value::Null);
            }
            let response: Value = serde_json::from_slice(unsafe {
                std::slice::from_raw_parts(result.data, result.length)
            }).unwrap();
            assert_eq!(unsafe { metochat_mls_v2_free_private_buffer(result.data, result.length) }, 0);
            (status, response)
        }
        let directory = tempfile::tempdir().unwrap();
        let path = directory.path().join("abi-title.db");
        let store = MlsDeviceStore::create(&path, OWNER, DEVICE, &KEY).unwrap();
        let conversation = format_uuid(random_id(0x32));
        let client = format_uuid(random_id(0x33));
        let peer = format_uuid([0x44; 16]);
        let reserve = json!({"operation":"reserve_group_title", "conversation_id":conversation,
            "client_id":client, "title":STANDARD.encode("Family 💬"), "member_ids":[peer]});
        assert_eq!(call(&store, [0x55; 16], reserve.clone()).0, 4); // Wrong account.
        let (code, saved) = call(&store, OWNER, reserve.clone());
        assert_eq!(code, 0);
        assert_eq!(saved["conversation_id"], json!(conversation));
        assert_eq!(saved["client_id"], json!(client));
        assert_eq!(saved["title"], json!(STANDARD.encode("Family 💬")));
        assert_eq!(call(&store, OWNER, reserve), (0, saved.clone())); // Same intent.
        assert_eq!(call(&store, OWNER, json!({"operation":"complete_group_title",
            "conversation_id":conversation})), (0, json!(false)));
        drop(store);
        let reopened = MlsDeviceStore::open(&path, OWNER, DEVICE, &KEY).unwrap();
        assert_eq!(call(&reopened, OWNER, json!({"operation":"pending_group_title"})), (0, saved));
    }

    #[test]
    fn rejects_invalid_ids_members_and_cannot_replace_unfinished_name() {
        let directory = tempfile::tempdir().unwrap();
        let store = MlsDeviceStore::create(&directory.path().join("invalid.db"), OWNER, DEVICE, &KEY).unwrap();
        let conversation = random_id(0x32);
        let client = random_id(0x33);
        let peer = [0x44; 16];
        for members in [vec![], vec![OWNER], vec![peer, peer], vec![[0; 16]]] {
            assert_eq!(store.reserve_group_title(conversation, client, "Family", &members),
                Err(TitleIntentError::InvalidInput));
        }
        assert_eq!(store.reserve_group_title([0; 16], client, "Family", &[peer]),
            Err(TitleIntentError::InvalidInput));
        assert_eq!(store.reserve_group_title(conversation, client, " Family", &[peer]),
            Err(TitleIntentError::InvalidInput));
        assert_eq!(store.reserve_group_title(conversation, client, "Fam\u{0000}ily", &[peer]),
            Err(TitleIntentError::InvalidInput));
        assert!(store.pending_group_title().unwrap().is_none());
    }
}
