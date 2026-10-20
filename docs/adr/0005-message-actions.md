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
p_target_conversation_id, p_client_id)` RPC** (`20261029120000_forward_message.sql`) that copies
the source row and its attachment rows with the same `storage_path`/`thumbnail_path`.
`verified_chat_media` is not used on this path — it would refuse a reused path whose first folder
is the *source* conversation; the RPC validates membership of both conversations (`MC007`), an
unused `p_client_id` (`MC008`), an active source message (`MC010`/`MC011`) and a target the caller
may write to (`MC017` when blocked) instead. The Storage `SELECT` policy of `chat-media` is widened
to `is_conversation_participant(chat_media_conversation_id(name)) OR has_chat_media_reference(name)`
— the latter is `security definer`, `stable`, granted to `authenticated` only, and answers whether
any message of a conversation the caller is in references that path. This keeps the private-bucket
guarantee while letting a forwarded file be read in the target chat without duplicating it. A
future optimization may transparently server-copy hot files; the client contract (one path → one
file) stays.

If `forward_message` is unavailable, the client falls back to (1): download the source bytes
(`DownloadMediaUseCase` → `LocalFile`) and forward via `MessageDraft` + `send_message`, so
forwarding remains offline-capable (queued in the outbox like any send, R-OFF-5).

Polls are forwarded via `create_poll` semantics inside `forward_message`: the question, options
and `multiple` are copied, votes are **not** carried over (the new poll starts at zero).

**Decision — UI/UX (senior UI Designer & UX Engineer critique):**
- *Discoverability:* "Forward" sits in `MessageActionsSheet` between Reply and Copy (top chunk
  is reactions → Reply → Forward → Copy → Star → Edit → Open in viewer → Delete). Order follows
  frequency (reply/forward are peer actions) and destructive Delete stays last. The icon is a
  forward arrow (`ic_forward`, not `ic_share`, which implies sharing outside the app).
- *Who acts:* the picker performs the forward itself and reports it, the way the location picker
  sends its own message. Nothing has to travel back through the navigation stack, so the chat
  screen keeps one job here: `ChatAction.RequestForward` → `ChatEffect.RequestForward(messageId)`
  → `ForwardMessageRoute`. A forward is independent of the composer, so a reply/edit in progress
  survives it untouched.
- *Conversation picker:* a modal bottom sheet (`ForwardMessageRoute(sourceMessageId)`,
  `SceneMetadata.bottomSheet()`, so the chat stays composed under it and swiping the sheet away
  pops the entry). It speaks the contacts sheets' language without depending on `feature:contacts`
  (R-MOD-2): 92 % height, form width, title + subtitle, search field, `OfflineBanner`, tiles. Rows
  are the app's tile (`MetoSettingTile` + `MetoAvatar`, R-COMP-47) — a peer's avatar and handle for
  a direct chat, the group photo (else the groups glyph) and its member count for a group. It lists
  **existing conversations** (direct + groups, paged, offline-first); the Archive is another list
  and is not offered here (ADR 0033). Presence dots are deliberately left out: the picker answers
  "where to", not "who is around".
- *Search:* the term is the server's question (`SearchConversationsUseCase` through
  `ConversationSearchController`, R-PAGE-8), normalized and debounced by `MetoUserSearch`
  (300 ms, keystrokes stay in the field, R-PERF-10). Offline — or when the server cannot be
  reached — the stored pages are matched on the device (name and handle) and the sheet says so
  ("Offline, only the chats on this device are searched"); a term the server could not answer
  offers `LoadMoreFooter`'s retry instead of wearing "no chats found".
- *Flow:* long press → Forward → sheet → tap a chat → the row's arrow becomes a spinner and the
  list stops taking taps → on success the sheet closes (the shell plays the hide animation) and the
  confirmation "Forwarded to <name>" is posted to the **app-wide** `LocalMetoToaster`, because a
  toast in the sheet's own host would be gone with it; the toast host plays `haptics.success()`
  (§11.7 — screens do not double-tick). A refusal keeps the sheet open, releases the row and is
  worded by `messageErrorText` in the sheet's own host. Tapping twice forwards once (the ViewModel
  holds the target in flight, R-FB-6). Forwarding into the *same* chat is allowed (notes to self).
- *Empty states:* no chats yet → "No chats yet" + "Start a chat first, then forward to it from
  here."; no match → "No chats found" + "Try a different name.". No "New chat" CTA: starting a chat
  lives in `feature:contacts`, and reaching it from here would invert the module graph — the copy
  says what to do instead.
- *Accessibility:* the tile is the button (`Role.Button`) and names the chat, its second line says
  the handle or the member count, and the arrow is decorative (`contentDescription = null`) so a
  row is not announced twice; the avatar is 48 dp (`MetoSpacing.touchTarget`). An untitled group is
  worded by the row (`chat_group_untitled`), never by the data (R-LANG-3).
- *Compose & performance (senior CMP dev):* one `StateFlow<ForwardUiState>` (`ImmutableList`,
  `WhileSubscribed(5s)`, `collectAsStateWithLifecycle`), built from three combined streams
  (`combine` stops at five typed parameters, so connectivity, pager status and the forward in
  flight are gathered into one `Environment`, as the chat list gathers its own). The lazy list has
  stable keys (`conversationId`) and `contentType` per row kind, placeholders while the first page
  is unknown, and `LoadMoreNearEnd` + `LoadMoreFooter` that stop autoloading after `Failed`
  (R-PAGE-6). The ViewModel holds no `Navigator` (R-NAV-5/6) and reads no `Clock`.
- *Edge cases:* an outgoing message that is not stored yet offers no Forward (no `messageId`);
  unsupported/system messages offer none either; a concurrent delete answers `MC011` → "This
  message no longer exists."; a blocked target answers `MC017` → the blocked copy; offline the
  forward waits in the outbox like any send (R-OFF-5).

**Decision — layering:** `ForwardMessageUseCase` (`core:domain`) owns the policy check and both
call shapes (a stored `Message`, or the ids the picker holds); `MessageRepository.forwardMessage`
(`core:data`) owns the RPC, the fresh `client_id`, the optimistic write into the target's pager and
the offline fallback. Feature modules inject only use cases (R-MOD-3/4); DTOs stay in `core:network`.

## Consequences

- A deleted message keeps a row forever (until the conversation is deleted); the cost is tiny.
- Stored messages converge with the server on the next refresh after a change signal; there is no
  per-message realtime payload (signals stay refresh hints, ADR 0002).
- Room schema v2 adds `reply_json`, `edited_at_micros` and `reactions_json`; its migration clears
  the cached messages and paging state (they are downloaded again) and keeps the outbox.
