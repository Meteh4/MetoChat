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

### 8. Forwarding a message into another conversation

**Context (product & UX):** Copying text does not cover daily use: users want to pass photos,
videos, voice notes, files, locations, stickers and polls to another chat without re-creating
them, with the same fidelity as the original. Forwarding is a P0 "day-1" flow (product-manager):
it is offered beside Reply/Copy/Edit, not as an afterthought.

**Decision — policy:** `MessageActionPolicy.canForward(message)` returns `isActive` (not deleted,
unsupported or system). Any participant can forward any active message they can read; no time
window. System messages and tombstones cannot be forwarded; the server re-checks and may fail
with `MC010`/`MC011`.

**Decision — transport:** A forward is a new message in the target conversation with a fresh
`client_id` and a copy of the source content:
- `text` / `location` / `sticker(bundled)` / `poll`: body + (for location) label/point or poll
  options are copied verbatim.
- `image` / `multi_image` / `video` / `audio` / `audio_file` / `document` / `sticker(uploaded)`:
  the Storage object is **not re-uploaded by the sender**. Two implementation choices were
  weighed (senior Kotlin & backend-architect perspective):
  1. *Storage copy* (server-side `storage.copy` or client download → re-upload into
     `<target>/<me>/<new_client_id>/` then `send_message` with new paths). Simple, respects
     existing `verified_chat_media(p_path, p_folder, ...)` folder checks, but doubles bytes
     for a popular forward and costs bandwidth.
  2. *Same path + RLS* (reuse the original `storage_path` in the new `message_attachments` rows).
     One copy on disk (ADR 0014: `media_files` keyed by path, `MediaDownloads.fileKey`),
     one download, both chats' bubbles stay in sync. Requires relaxing the Storage read policy
     and bypassing the folder check.

The chosen design is **(2) with a server-side `forward_message(p_source_message_id,
p_target_conversation_id, p_client_id)` RPC** that copies the source row and its attachment rows
with the same `storage_path`/`thumbnail_path`. `verified_chat_media` is not used on this path;
the RPC validates membership and `canForward` semantics instead. The Storage `SELECT` policy for
`chat-media` is widened to `is_conversation_participant(chat_media_conversation_id(name)) OR
has_forward_reference(name, auth.uid())` (existence of a `message_attachments` row in a
conversation of the caller). This keeps the private-bucket guarantee while allowing a forwarded
file to be read in the target chat without duplication. A future optimization may transparently
server-copy hot files; the client contract (one path → one file) stays.

If `forward_message` is unavailable, the client falls back to (1): download the source bytes
(`DownloadMediaUseCase` → `LocalFile`) and forward via `MessageDraft` + `send_message`, so
forwarding remains offline-capable (queued in the outbox like any send, R-OFF-5).

Polls are forwarded via `create_poll` semantics inside `forward_message`: the question, options
and `multiple` are copied, votes are **not** carried over (the new poll starts at zero).

**Decision — UI/UX (senior UI Designer & UX Engineer critique):**
- *Discoverability:* "Forward" sits in `MessageActionsSheet` between Reply and Copy (top chunk
  is reactions → Reply → Forward → Copy → Star → Edit → Open in viewer → Delete). Order follows
  frequency (reply/forward are peer actions) and destructive Delete stays last. Icon is a forward
  arrow (`ic_forward`, not `ic_share` which implies external share) with label "Forward".
- *Conversation picker:* A modal bottom sheet (`ForwardMessagesRoute`, `SceneMetadata.bottomSheet()`)
  reuses the existing Create-Chat/People sheet language: `ContactsSheetLayout` with a glass chrome
  header, search field (debounced, same `MetoUserSearch` contract), and conversation rows
  (`ConversationListItem` with avatar, title, last-message preview, online dot). It lists **existing
  conversations** (direct + groups, paginated, offline-first) — the "create-chat/people sheet"
  pattern, not a new visual language. Empty states are first-class: no conversations → "No chats
  yet" with "New chat" CTA; no search matches → "No chats found" with clear; offline → stored
  conversations only + `OfflineBanner`.
- *Flow:* Long-press → Forward → bottom sheet → pick chat → sheet collapses (300 ms glass spring,
  R-MOT) → `forward_message` → success toast `Info` ("Forwarded to <name>") with haptic
  `success()`, or error toast `Error` with retry. A double-tap is guarded (one action per sheet,
  `hasActed`, R-FB-6). Selecting the *same* conversation is allowed (forwarding to self is a valid
  use-case for notes). Forwarding cancels any active composer mode (reply/edit) to avoid ambiguity.
- *Accessibility:* Every row is 48 dp+ (`R-COMP`/`R-LANG-3`), has `contentDescription` ("Forward to
  %1$s"), and announces its kind (direct/group). The picker traps focus; its search field is
  `rememberTextFieldState` so keystrokes do not churn ViewModel state (R-PERF-10).
- *Compose & performance (senior CMP dev):* Picker state is `StateFlow<ForwardUiState>` with
  `ImmutableList`, `WhileSubscribed(5s)`, `collectAsStateWithLifecycle`; lazy list has stable
  `key` (conversationId) + `contentType`; load-more uses `LoadMoreNearEnd`/`LoadMoreFooter` and
  stops autoloading after `Failed` (R-PAGE-6). Animations use `MaterialTheme.motionScheme` specs;
  emoji entrance and burst logic are unchanged. ViewModel has no `Navigator` (R-NAV-5/6); it emits
  `Effect.Forwarded` which the destination maps to `onForwarded(targetId)`.
- *Edge cases:* Forwarding a failed/outgoing message is hidden (no `messageId`); unsupported/system
  messages offer no Forward; a concurrent delete may cause `MessageNotFound` → toast; blocked peer
  → `MC017` → `ChatError.Blocked` inline.

**Decision — layering:** `ForwardMessageUseCase` (`core:domain`) owns the policy and the fallback
mapping `Message → MessageDraft`; `MessageRepository.forwardMessage` (`core:data`) owns the RPC and
offline fallback. Feature modules inject only the use case (R-MOD-3/4). DTOs stay in `core:network`.

## Consequences

- A deleted message keeps a row forever (until the conversation is deleted); the cost is tiny.
- Stored messages converge with the server on the next refresh after a change signal; there is no
  per-message realtime payload (signals stay refresh hints, ADR 0002).
- Room schema v2 adds `reply_json`, `edited_at_micros` and `reactions_json`; its migration clears
  the cached messages and paging state (they are downloaded again) and keeps the outbox.
