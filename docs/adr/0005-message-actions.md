<!--suppress SpellCheckingInspection -->
# ADR 0005: Message actions (reply, edit, delete, react) and deleting a chat

- **Status:** Accepted
- **Date:** 2026-10-11

## Context

Users need to quote a message when they reply, fix a typo, take back a message, react without
writing, and remove whole chats from their list. Messages are kept on the device
([ADR 0004](0004-offline-first-pagination.md)), so every change of a message that is already stored
must reach the devices that store it. The design must cost nothing to run and work on Android,
iOS and Desktop.

Server side: `supabase/migrations/20261011120000_message_actions.sql` (M6).

## Decisions

### 1. The server enforces every limit; the app only mirrors them
`MessageActionPolicy` (`core:domain`) decides which actions the UI offers. The RPCs check the same
rules again and fail with `MC010 message_action_not_allowed` / `MC011 message_not_found`:

| Action | Who | Window | Kinds |
| --- | --- | --- | --- |
| Edit (`edit_message`) | sender | 15 minutes | text, and the caption of image / video / document messages |
| Delete for everyone (`delete_message_for_everyone`) | sender | 48 hours | any message that is not deleted |
| Delete for me (`delete_messages_for_me`) | any participant | none | any |
| React (`set_message_reaction`) | any participant | none | not deleted; one reaction per user and message, `null` removes it |
| Delete chat (`delete_conversation`) | any participant | none | the chat, for this user only |

### 2. Deleting for everyone leaves a tombstone
The row stays with `deleted_at` set; body, location, reactions and attachment rows are removed, and
the kind is kept so the app can show "This message was deleted". The sender's app deletes the files
from Storage afterward (on a best-effort basis: a file without an attachment row is unreachable). SQL never
deletes from `storage.objects`.

### 3. Per-user deletion never touches the shared rows
- `message_hidden` lists the messages one user removed from their own view.
- `conversation_participants.cleared_at`: messages up to this instant are gone for that user.
- `conversation_participants.hidden_at`: the chat leaves that user's list until a newer message
  arrives. Deleting a chat sets both, so it comes back empty when the peer writes again.

### 4. Replies carry a snapshot of the quoted message
`message_details.reply_to` holds the quoted message's id, sender, kind, a text excerpt (200
characters) and a thumbnail path. Editing or deleting the quoted message refreshes the quotes of
it. The outbox stores the reply preview with the queued message, so a reply written offline shows
its quote at once.

### 5. Change sync for stored messages
Every change of a message (edit, deletion, reaction, a quoted message changing) bumps
`messages.updated_at`. After each refresh of a conversation's newest page the repository calls
`get_message_changes(since)` and applies the changed rows, the ids the user hid and the
`cleared_at` instant to the messages already on the device. Messages not on the device are left
alone (they arrive whole with their page, so the stored timeline never gets gaps). The cursor is
kept in the `metadata` table (`message_changes:<conversation>`) and every sync steps back 10 s, since
a slower transaction can commit an earlier `updated_at`. Applying a change twice is harmless.

### 6. Actions are online-only
Unlike sending (R-OFF-5), these actions are not queued: they depend on time windows and on the
current state of the message on the server, and a queued "delete for everyone" that fails hours
later would surprise the user. Offline, the action fails at once with `MessageError.Network`. On
success the repository writes the server's answer to the stored copy, so the UI updates without
waiting for the next sync.

### 7. UI
- Long press opens `MessageActionsSheet`: quick reactions, reply,
  copy, edit, delete. Swiping a message to the right starts a reply.
- Reply and edit are composer modes (`ComposerModeUi`) shown above the field; editing fills the
  field and saves instead of sending.
- Tapping a quote scrolls to the quoted message and highlights it, when it is loaded.
- Long-pressing a chat in the list (or the chat screen's menu) asks to delete it.
- These transient menus and confirmations are UI state of the screen, not destinations
  (R-NAV-16).

## Consequences

- A deleted message keeps a row forever (until the conversation is deleted); the cost is tiny.
- Stored messages converge with the server on the next refresh after a change signal; there is no
  per-message realtime payload (signals stay refresh hints, ADR 0002).
- Room schema v2 adds `reply_json`, `edited_at_micros` and `reactions_json`; its migration clears
  the cached messages and paging state (they are downloaded again) and keeps the outbox.
