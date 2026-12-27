# Schema

| Table | Purpose | RLS |
| --- | --- | --- |
| `profiles` | Public profile per user (`username`, `display_name`, `avatar_url`, and since `20261019120000_profile_details.sql` `first_name` 2–32, `last_name` ≤32, `bio` ≤140). Created by the `on_auth_user_created` trigger from the sign-up metadata (`display_name`, or `full_name` / `name` from OAuth), which also generates a unique `username` (`^[a-z0-9_]{3,20}$`). Once a user entered a first name, the `profiles_sync_display_name` trigger keeps `display_name` = `first_name last_name` (≤65), so every RPC keeps reading `display_name`. | Select: signed-in users. Update: own row only (the app edits names, username, bio and `avatar_url` through it; a taken username is refused by `profiles_username_key`). No client inserts/deletes. |
| `friendships` | One row per pair: `requester_id`, `addressee_id`, `status` (`pending` / `accepted` / `declined`). | Select: own rows only. No direct writes. |
| `conversations` | A chat (`kind` direct / group, `created_at`, `last_message_at`). | Select: participants only. No direct writes. |
| `conversation_participants` | Members of each conversation, with group role (`admin` / `member`), each member's read cursor `last_read_at` (every message up to it has been seen), that member's notification mute `muted_until` (`null` = not muted, far future = until switched back on), that member's pin `pinned_at` (`null` = not pinned; a pinned chat leads that member's list — ADR 0032) and that member's archive `archived_at` (`null` = not archived; an archived chat is in that member's Archive and not in their chat list — ADR 0033). | Select: members of your conversations. No direct writes. |
| `messages` | One row per message: `sender_id`, `client_id`, `kind` (`text`, `image`, `multi_image`, `video`, `audio`, `document`, `location`, `system`), `body` (text, event JSON, or optional media caption, up to 4000 characters), `latitude` / `longitude` / `location_label` for locations, server-authored `link_preview` / `link_preview_suppressed` for `text` URL cards ([ADR 0045](../docs/adr/0045-link-previews.md)), `created_at`. `(sender_id, client_id)` is unique, so a retried send is stored once. System membership events are written only by group RPCs and cannot be edited, replied to, reacted to, starred, deleted, or hidden through message actions. | Select: participants only. No direct writes. |
| `link_preview_cache` | Server-only SHA-256 cache of SSRF-validated `unfurl-link` results (`ready` 24h TTL, `empty` 1h TTL) read synchronously by `send_message` / `edit_message` and written by `unfurl-link`; expired rows and unreferenced thumbnails in the public `link-previews` Storage bucket (2 MiB raster limit) are swept opportunistically by `purge_expired_link_previews` ([ADR 0045](../docs/adr/0045-link-previews.md)). | `service_role` only; no direct client writes. |
| `link_unfurl_rate_limits` | Per-user fixed-window rate limiter (`consume_link_unfurl_quota`, 20 live outbound fetches/minute) protecting `unfurl-link` from abuse ([ADR 0045](../docs/adr/0045-link-previews.md)). | `service_role` only; no direct client access. |
| `message_attachments` | One row per file of a message, ordered by `position`: Storage path, MIME type and size (taken from Storage, not from the app), original file name, width / height, duration, video thumbnail path, voice waveform. | Select: participants only. No direct writes. |
| `message_mentions` | One row per member a message calls by name: `message_id`, `user_id`, primary key on the pair and an index on `(user_id, created_at)` for "what mentions me". Written by `send_message` only and also carried in `message_details.mentioned_user_ids` ([ADR 0040](../docs/adr/0040-group-mentions.md)). | Select: participants only. No direct writes. |
| `sticker_packs` | Account-owned pack names and timestamps, with deletion tombstones for offline conflict resolution. | Select/insert/update: own `user_id` only. |
| `sticker_pack_items` | Account-owned sticker metadata and private Storage path; deleted stickers remain as tombstones. | Select/insert/update: own `user_id`; composite foreign key keeps every item in the same user's pack. |
| `device_tokens` | Push registrations: one row per app installation (`platform` `android`/`ios`/`desktop`, `token` = Firebase Installation ID or APNs device token, `updated_at` refreshed by every registration). Unique on `(platform, token)`, so re-registering moves a device to the account that just signed in. | Select/insert/update/delete: own rows only (writes go through the RPCs below). |
| `notification_preferences` | One row per account: `messages_enabled`, `groups_enabled`, `friend_requests_enabled`, `mentions_enabled` (a mention still reaches the reader while the group is muted or its switch is off, [ADR 0040](../docs/adr/0040-group-mentions.md)) and `preview_enabled` (defaults, materialized on first read by `get_notification_preferences`). | Select/update: own row only (writes go through the RPC below). |
| `message_tombstones` | Minimal PII-free tombstone rows (`message_id`, `conversation_id`, `deleted_at`) written when hard-deleting a user's messages during account deletion so surviving group members' `get_message_changes` delta sync evicts those messages from Room (`20261030120000_account_deletion.sql`, [ADR 0036](../docs/adr/0036-account-deletion.md)). | Select: conversation participants only. No direct writes. |
| `dsar_export_jobs` | Asynchronous DSAR data export jobs per user (`pending` → `processing` → `ready` / `expired` / `failed`), delivery method (`in_app` / `email`), Storage path in private `dsar-exports`, size, and 24-hour `expires_at` (`20261031120000_dsar_data_export.sql`, [ADR 0037](../docs/adr/0037-dsar-data-export.md)). | Select: own `user_id` only. Mutated exclusively via RPCs and `export-user-data`. |
| `device_sessions` | Mirror of the account's GoTrue sessions for Profile › Security › Devices: one row per `auth_session_id` (unique), with the installation id the app keeps, a device name (null until the installation reports one — the app shows a localized neutral label, so no English noun is stored), `platform` (`android` / `ios` / `desktop` / `unknown`), OS and app versions, `created_at` (the sign-in time), `last_seen_at` (heartbeat) and the revocation tombstone (`revoked_at`, `revoked_reason`). Sessions that only exist in `auth.sessions` (pre-migration or browser OAuth) are backfilled on read (`20261101120000_device_sessions.sql`, [ADR 0038](../docs/adr/0038-device-sessions.md)). The RPCs write GoTrue's own `auth.sessions` / `auth.refresh_tokens` (what its logout and `RevokeTokenFamily` do); re-run the staging checks in the staging section of the ADR after a Supabase Auth upgrade. Closed rows older than 30 days are swept by the `purge_revoked_device_sessions` `pg_cron` job when the extension is available; on a project without `pg_cron` the migration says so with a notice and the owned sweep in `reconcile_device_sessions()` remains the only cleanup. | Select: own rows only. No client inserts/updates/deletes; every write goes through the RPCs below, which also re-check the caller's GoTrue session (`MC028`). |
| `user_presence` | Per-account presence state and audience setting (`visibility`: `everyone` / `friends` / `nobody`, `is_online`, `last_seen_at`, `lease_expires_at`, `updated_at`) isolated out of `profiles` (`20261102120000_last_seen_privacy.sql`, `20261103120000_presence_multidevice_and_reciprocity.sql`, [ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). | Select: own row only. Mutated exclusively through `security definer` RPCs and triggers. |
| `user_presence_leases` | Per-client/per-session active leases (`(user_id, client_key)`, `auth_session_id`, `lease_expires_at`) so locking one device or revoking one session never drops another open device offline ([ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). | No direct client grants; managed solely by `heartbeat_presence`, `disconnect_presence`, device-revocation triggers, and `reconcile_expired_user_presence`. |

Social-graph and chat writes go through `security definer` RPCs that enforce the rules atomically (no self-friendship, chats only between friends, one direct chat per pair). Sticker backups use authenticated table upserts protected by the RLS policies below:

> **Historical (superseded by `20270119120000_plaintext_messaging.sql`):** the next two
> paragraphs describe the write guard and location shape of the removed sealed/MLS design.

**Pre-release message write guard (historical):** `20261130120000_message_security_write_guard.sql` guards
UPDATEs of previously sealed rows against plaintext downgrades and refuses new plaintext content
in edits to legacy user rows inside enabled groups. Message identity and encryption markers are
immutable across UPDATEs, preventing direct-to-group row moves or retroactive sealing. It also locks
group INSERTs against the rollout
switch and rejects signed rows that carry cleartext location coordinates or link previews. Metadata
refresh, content-clearing deletes, quote scrubbing and server-authored membership events remain
possible. It does **not** make direct chats or disabled groups E2EE, protect Storage/attachments, or
replace the universal ciphertext-only release migration (ADR 0058). The migration has only been exercised with isolated PGlite fixtures; do not treat it as applied to a live project.

**Encrypted location shape (historical):** `20261201120000_encrypted_location_shape.sql` permits `location`
messages whose coordinates and label are only in the sealed envelope and requires public location
columns to be null for every encrypted row, including direct chats. Plaintext locations retain
mandatory coordinates. The atomic constraint change refuses to apply if existing sealed rows have
public coordinates: inspect them in staging and do not silently erase data. Isolated SQL and client
fixture tests are not a protocol/security review, nor evidence this migration is live.

| RPC | Used by |
| --- | --- |
| `send_friend_request(p_addressee_id)` | Add friend sheet. Returns `accepted` when the other user had already asked you. |
| `respond_to_friend_request(p_request_id, p_accept)` | Add friend sheet, incoming requests |
| `get_incoming_friend_requests(p_before_sent_at?, p_before_id?, p_limit = 50)` | Add friend sheet, keyset pagination (newest first) |
| `get_friends(p_after_sort_key?, p_after_id?, p_limit = 50)` | Create chat sheet, keyset pagination by `profile_sort_key(display_name, username)` |
| `create_direct_conversation(p_friend_id)` | Create chat sheet. Returns the existing chat if there already is one. |
| `get_my_group_conversations(p_conversation_id?, p_before_activity_at?, p_before_id?, p_limit = 50)` | Groups tab and group settings: group photo path, member roles, last message, unread count, participants (each with their `last_read_at` read cursor, for the per-member "Seen by" lists — [ADR 0046](../docs/adr/0046-group-member-read-receipts.md)), and `last_message_mentions_me` ([ADR 0040](../docs/adr/0040-group-mentions.md)). |
| `create_group_conversation(p_title, p_member_ids)` | Creates a group with the caller as administrator and server-persisted member-added events. |
| `rename_group_conversation(p_conversation_id, p_title)` | Renames a group; administrator only. |
| `set_group_photo(p_conversation_id, p_photo_path)` | Changes the private group photo; administrator only, and validates that the path belongs to an uploaded image in `chat-media`. |
| `add_group_members(p_conversation_id, p_member_ids)` | Adds accepted friends; administrator only, with server-persisted member-added events. |
| `set_group_member_role(p_conversation_id, p_member_id, p_role)` | Changes a member/admin role; administrator only, and the final administrator cannot be demoted. |
| `remove_group_member(p_conversation_id, p_member_id)` | Removes a regular member; records the membership event before changing membership. |
| `leave_group_conversation(p_conversation_id)` | Leaves a group; records the membership event before changing membership. |
| `get_my_conversations(p_conversation_id?, p_before_activity_at?, p_before_id?, p_before_pinned?, p_archived = false, p_limit = 50)` | Chats tab and its Archive (`p_archived = true`: the two lists are disjoint), and the chat header: peer, last message (with kind, attachment count, file name, duration), unread count (capped at 100), peer's read cursor, mute end, pin instant, archive instant, and whether that newest message calls the reader by name (`last_message_mentions_me`, the in-app banner's half of [ADR 0040](../docs/adr/0040-group-mentions.md)) |
| `send_message(p_conversation_id, p_client_id, p_kind, p_body?, p_attachments = '[]', p_location?, p_reply_to_id?, p_mentions = '[]', p_suppress_link_preview = false)` | Chat screen and location picker. Idempotent per client id. Verifies that every attachment was uploaded into the message's own folder. `p_mentions` carries a group text message's member ids ([ADR 0040](../docs/adr/0040-group-mentions.md)). For `text` messages with a URL, attaches fresh `link_preview_cache` metadata synchronously or dispatches `unfurl-link` asynchronously unless `p_suppress_link_preview` is `true` ([ADR 0045](../docs/adr/0045-link-previews.md)). |
| `forward_message(p_source_message_id, p_target_conversation_id, p_client_id)` | Forward sheet, for a message that carries no file (text, location, poll, bundled sticker): it copies the stored row and returns it as `setof message_details`, so the copy is written exactly the way `send_message` writes one and the message triggers run for it. Idempotent per client id, and it refuses a tombstone, a membership event or a message with attachments (`MC010`) — a forward of a file is a client upload through `send_message` instead (ADR 0005 §8). |
| `get_messages(p_conversation_id, p_before_created_at?, p_before_id?, p_limit = 50)` | Chat screen, keyset pagination (newest first) |
| `search_messages(p_conversation_id, p_query, p_before_created_at?, p_before_id?, p_limit = 30)` | Chat search bar: the messages of one conversation whose text, media caption, or unfurled `link_preview` metadata (`title`, `description`, `site_name`, `domain` — [ADR 0045](../docs/adr/0045-link-previews.md)) contains `p_query`, newest first, with the same visibility rules and the same keyset as `get_messages` (R-PAGE-8) |
| `mark_conversation_read(p_conversation_id, p_last_message_id)` | Chat screen, while visible. Never moves the cursor back. |
| `register_device_token(p_platform, p_token)` | Notification settings and startup: registers (or moves) this installation's push target for the signed-in account. `MC020` when the platform or the token is malformed. |
| `unregister_device_token(p_token)` | Sign-out, a revoked permission, or a target the platform retired. Unknown tokens are ignored. |
| `get_notification_preferences()` | Notification settings. Materializes the default row on first read. |
| `set_notification_preferences(p_messages_enabled, p_groups_enabled, p_friend_requests_enabled, p_preview_enabled, p_mentions_enabled)` | Notification settings. Returns the stored row. |
| `set_conversation_muted(p_conversation_id, p_muted_until)` | Chat menu ("Mute notifications"): `null` switches a conversation's notifications back on. |
| `set_conversation_pinned(p_conversation_id, p_pinned)` | Chat list ("Pin chat" / "Unpin chat"): pins the chat for this participant only, so it leads the list; `false` unpins it ([ADR 0032](../docs/adr/0032-conversation-pinning.md)). |
| `set_conversation_archived(p_conversation_id, p_archived)` | Chat list ("Archive chat" / "Unarchive chat"): moves the chat to this participant's Archive, keeping the first archive instant; `false` brings it back to the chat list. A new message does not unarchive it ([ADR 0033](../docs/adr/0033-conversation-archive.md)). |
| `delete_account(p_email, p_code)` | Profile ("Delete account"): verifies the signed-in user's email (`MC022`) and fresh `auth.reauthenticate()` one-time code (`MC023`), marks the account's unreferenced registry rows `deletion_eligible` so the P06-024 worker can erase them through the Storage API (`avatars`, `sticker-library`, `dsar-exports`, `chat-media`) — it deletes no catalog row and, with the worker knobs closed, **erases nothing today**; the limits of what deletion can reach are stated separately in [ADR 0036 §5](../docs/adr/0036-account-deletion.md) — deletes 1:1 conversations, exits groups (recording `message_tombstones` for hard-erased messages and transferring admin if needed), and deletes `auth.users` ([ADR 0036](../docs/adr/0036-account-deletion.md)). |
| `get_latest_data_export_job()` | Profile ("Export your data"): reconciles expired/stale export jobs and returns the user's latest DSAR export job plus `next_allowed_request_at` ([ADR 0037](../docs/adr/0037-dsar-data-export.md)). |
| `request_data_export(p_delivery_method)` | Profile ("Export your data"): enqueues an asynchronous DSAR data export (`in_app` or `email`), enforcing a single-active-job guard (`MC025`) and a 1-per-24h rate limit (`MC024`), and dispatches `export-user-data` ([ADR 0037](../docs/adr/0037-dsar-data-export.md)). |
| `register_device_session(p_device_id, p_device_name, p_platform, p_os_version?, p_app_version?)` | Startup and account switch: upserts this installation's row for its own GoTrue session (sanitized name/versions, `last_seen_at` refreshed) ([ADR 0038](../docs/adr/0038-device-sessions.md)). |
| `touch_device_session()` | Foreground and Realtime heartbeat; the database ignores calls less than 60 seconds apart. |
| `list_device_sessions()` | Profile ("Devices"): reconciles vanished sessions, backfills `auth.sessions`, and returns every live device with `is_current` for the caller's own session, current first then by `last_seen_at`. |
| `revoke_device_session(p_device_session_id)` | Profile ("Devices" › Sign out): revokes the session's whole refresh-token family, deletes the `auth.sessions` row, and marks the mirror row `user_revoked`. `MC029` when the row is not a live session of the caller; the caller's next call after being revoked elsewhere fails with `MC028`. |
| `revoke_other_device_sessions()` | Profile ("Devices" › Sign out all other devices): revokes the refresh-token family of, and deletes, every GoTrue session of the account except the caller's (including sessions that were never listed), then closes their mirror rows. Returns how many were ended. |
| `heartbeat_presence(p_ttl_seconds = 90, p_client_id = 'default')` | Foreground lease loop: renews `(user_id, client_key)` in `user_presence_leases`, stamps authoritative `last_seen_at`, aggregates `max(lease_expires_at)` onto `user_presence`, and fans out `inbox:{peer}` `presence_changed` on offline → online transitions ([ADR 0039](../docs/adr/0039-last-seen-and-presence-privacy.md)). |
| `disconnect_presence(p_client_id = null)` | Foreground exit and `SignOutUseCase`: removes this client's lease and marks `user_presence` offline only when no other active device lease remains. |
| `get_my_presence_settings()` | Startup and Profile ("Last seen & online"): returns `visibility`, `last_seen_at`, and `server_now`. |
| `set_presence_visibility(p_visibility)` | Profile ("Last seen & online"): validates `everyone` / `friends` / `nobody` (`MC030` otherwise) and signals affected peers. |
| `get_peer_presence(p_user_ids)` | Batch-fetches block- and symmetric-reciprocity-filtered `is_online`, `last_seen_at`, `lease_expires_at`, and `server_now`. |
| `get_my_online_peers()` | Seeds currently permitted online friends and conversation participants (`everyone` and `friends` audiences) with `lease_expires_at` and `server_now`. |
| `get_unread_message_count(p_user_id)` | `send-push` only (app icon badge). Service role; not callable by the app. |

Every list RPC clamps `p_limit` to 1–100 and returns the first page when called without a cursor (`20261010120000_pagination.sql`, [ADR 0004](../docs/adr/0004-offline-first-pagination.md)). The app stores these pages in its device database, so it also works offline.

Domain errors use custom SQLSTATE codes (`MC001` user not found … `MC401` not authenticated) that the app maps to typed errors. `MC008` means an invalid message; media messages add `MC009` (an attachment is not in Storage; the app uploads it again and retries); group operations use `MC012`–`MC016` for title, permissions, last-administrator protection, capacity, and required members. A mention array is part of that `MC008` check; the feature itself is described in [ADR 0040](../docs/adr/0040-group-mentions.md), and [Push notifications](push.md) explains the push it sends.

Group photos and server-persisted join / leave events are added by `20261015120700_group_photos_and_membership_events.sql` and `20261015120800_group_photos_and_membership_events.sql`. The enum change is isolated so PostgreSQL commits the new `system` message kind before RPCs reference it.

**Storage.** Photos, videos, voice messages and documents are stored in the **private** bucket `chat-media` (50 MB per file, the free-plan limit), created by `20261009120000_media_messages.sql`:

| Path | Who may read | Who may upload | Who may delete |
| --- | --- | --- | --- |
| `<conversation_id>/<sender_id>/<client_id>/<index>.<ext>` | Participants of the conversation | The user `<sender_id>`, if they are a participant | The sender, while no message references the file |
| `<conversation_id>/<admin_user_id>/<photo_id>/group-photo.jpg` | Participants of the group | A participant may upload into their own folder; only an administrator can set the current photo path | The uploader, while no message references the file |

Objects are never overwritten. Group photos are re-encoded as JPEG (maximum 640 px, quality 84) before upload; their Storage paths stay private and load with authenticated image headers. The app shows photos through authenticated URLs and plays videos and voice messages through signed URLs (6 h). See [ADR 0003](../docs/adr/0003-media-messages.md).

The **private** `sticker-library` bucket (5 MB per PNG/WebP/GIF file) and its tables are created by
`20261015120300_sticker_library_backup.sql`; `20261022120000_gif_stickers.sql` adds GIF to the
bucket, the row constraints and `send_message` ([ADR 0022](../docs/adr/0022-stickers.md)). Paths
are `<user_id>/<pack_id>/<sticker_id>.<ext>`;
users can read, replace, and delete objects only inside their own first-level folder.
Sticker-library metadata is read in keyset pages. The app syncs it in the background while online,
keeps the Room copy usable offline, and uses deletion tombstones so an offline removal does not
restore on reconnect. Sticker-pack backups are separate from message attachments and are never
public.

The **public** `avatars` bucket (2 MiB per JPEG/PNG/WebP file) is created by
`20261019120000_profile_details.sql`. Paths are `<user_id>/<photo_id>.jpg`; users upload, replace
and delete objects only inside their own first-level folder, and anyone can read them (profile
photos are shown wherever a user appears, and OAuth avatars are public URLs already). The app
re-encodes a photo as JPEG (maximum 512 px, quality 86) before uploading, writes every change to a
fresh path, points `profiles.avatar_url` at its public URL and then deletes the previous object,
so avatar URLs can be cached forever. See [ADR 0017](../docs/adr/0017-profile-editing.md).

**Maps.** Location messages use OpenStreetMap tiles and the public Nominatim geocoder directly from the app. They are free and need no key and no Supabase configuration.

**Realtime.** Everything runs on **private** channels authorized by RLS policies on `realtime.messages` (Realtime Authorization):

| Channel | Events | Who may join |
| --- | --- | --- |
| `online-users` | Presence (online status) | Signed-in users |
| `conversation:<id>` | `messages_changed` (sent by a trigger via `realtime.send`), `typing` (sent by clients) | Participants |
| `inbox:<user_id>` | `conversations_changed` (new message, new chat, read cursor moved) | That user only |

Broadcast payloads are only refresh signals; the app re-reads through the RPCs above. `friendships` stays in the `supabase_realtime` publication (Postgres Changes as refresh signals). See [ADR 0002](../docs/adr/0002-messaging-architecture.md) for the design.

