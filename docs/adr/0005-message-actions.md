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

**Retention amendment (2026-10-31):** `20261129120000_preserve_message_hidden.sql` removes the
90-day expiry for `message_hidden`. A delete-for-me marker must remain while its message exists,
regardless of age, so an older message cannot reappear on another device, in search, or in an
export. The marker's foreign keys already cascade when the underlying message or user account is
actually deleted; deleting a chat can also replace individual markers with the participant's
`cleared_at` cutoff. This never deletes the shared message for other participants. The old
`retention_hidden_ttl_days` setting is removed; `hidden_deleted` remains in the retention audit
schema and RPC for compatibility but is zero for new runs. The original migration remains intact
for projects where it has already been applied.

**Existing deployments:** An older retention job may already have deleted markers. That lost
per-user intent cannot be reconstructed safely from the surviving message rows. Inspect historical
`retention_run_log.hidden_deleted` as an initial signal, then have privacy/product owners assess
affected accounts and appropriate remediation before claiming historical deletes remain hidden.

### 4. Replies carry a snapshot of the quoted message
`message_details.reply_to` holds the quoted message's id, sender, kind, a text excerpt (200
characters) and a thumbnail path. Editing or deleting the quoted message refreshes the quotes of
it. The outbox stores the reply preview with the queued message, so a reply written offline shows
its quote at once.

**Sealed direct/group replies:** The server stores and validates only `reply_to_id` (same
conversation, not deleted, not a system event). This exposes the reply graph as metadata, but the
quoted text, file name and preview are inside the authenticated ciphertext, not in an RPC body or a
plaintext column. No thumbnail or file key is copied into that snapshot: a reply must not grant
access to media from an earlier group epoch. Recipients prefer the snapshot only when its id and
sender match the server's link; a deleted target hides it. If the quoted message is also opened on
the device, its latest content supplies the preview instead. A mismatched link is hidden rather
than misattributed. Editing the reply preserves its sealed snapshot. Old E2EE sends that never
stored a reply id cannot be reliably reconstructed after the fact.

> **Correction (ADR 0087, 2026-12-27):** the sealed-reply paragraph above described the removed
> E2EE design. Replies are plaintext now: the server stores the quoted message's `reply_to_id`
> and its snapshot fields alongside the message content, readable server-side like the message
> itself. The id/sender matching and deleted-target rules above still apply; nothing about a
> reply is sealed, and no epoch or file-key boundary exists.

### 5. Change sync for stored messages
Every change of a message (edit, deletion, reaction, a quoted message changing) bumps
`messages.updated_at`. After each refresh of a conversation's newest page the repository calls
`get_message_changes(since)` and applies the changed rows, the ids the user hid and the
`cleared_at` instant to the messages already on the device. Messages not on the device are left
alone (they arrive whole with their page, so the stored timeline never gets gaps). The cursor is
kept in the `metadata` table (`message_changes:<conversation>`) and every sync steps back 10 s, since
a slower transaction can commit an earlier `updated_at`. Applying a change twice is harmless.

### 6. Actions are online-only, with honest offline UI for time-windowed actions

Unlike sending (R-OFF-5), actions on stored messages are not queued in the outbox (R-OFF-10): they
depend on time windows (`15 minutes` for `edit_message`, `48 hours` for
`delete_message_for_everyone`) and on the current state of the shared row on the server. Offline,
the repository refuses the action at once with `MessageError.Network`; on success it writes the
server's answer to the stored copy, so the UI updates without waiting for the next sync.

Two ways of handling **Edit** and **Delete for everyone** while offline were weighed
(`engineering-realtime-collaboration-engineer`, `product-dx-engineer`, Senior UI/UX Designer,
Senior Compose Multiplatform Developer & Senior Kotlin Developer perspectives):

1. *Time-windowed outbox queue* — record pending `edit_message` and `delete_message_for_everyone`
   mutations in the local outbox (or a companion queue) and replay them when connectivity returns,
   letting the server reject them with `MC010` if the window has expired by then. **Rejected:**
   - **False revocation & privacy hazard:** "Delete for everyone" is a revocation promise. Queuing it
     offline (or hiding the bubble optimistically) misleads the sender into believing a sensitive
     message has been retracted while every online participant continues to read, copy, quote and
     forward the live row on the server.
   - **Late window-expiry surprises:** the server checks `now() - m.created_at` when the RPC runs,
     not when the user tapped. An edit queued at minute 14 on a subway or a deletion queued near hour
     48 on a flight fails after the user has moved on, forcing a silent rollback or an out-of-context
     error.
   - **Outbox single responsibility:** `outbox` (`OutboxEntity`, [ADR 0004](0004-offline-first-pagination.md),
     [ADR 0034](0034-composer-drafts.md)) is a FIFO delivery queue of unconfirmed outgoing messages
     keyed by `client_id`, with media upload plans and retry state. Mixing `message_id`-keyed
     mutations of already-stored rows into it couples unrelated lifecycles and violates R-OFF-10.
2. *Honest offline UI (disable when offline + reason text)* — **chosen.** Keep the actions
   online-only in `OfflineFirstMessageRepository` (R-OFF-10), and make the UI tell the truth before
   the user acts so they are never lured into an edit or revocation that is certain to fail with
   `MessageError.Network`:
   - **`MessageActionsSheet` ("Edit"):** while `MessageActionPolicy.canEdit` is `true` (the sender's
     own editable message within 15 minutes), the "Edit" row stays in its place rather than
     disappearing (R-COMP-20 — hiding it would read as "the 15-minute window passed"). When
     `isOffline` is `true`, the row is disabled (`enabled = false`, `0.38f` alpha in the layer phase
     per R-MOT-4, `Role.Button` with disabled semantics per R-COMP-28) and shows the second-line
     reason *"Editing needs a connection."* (`chat_actions_edit_offline_reason`, R-COMP-29).
   - **`ChatComposer` (connection lost mid-edit):** if the user started editing while online and the
     connection drops before they save (`ComposerModeUi.Editing` while `isOffline` is `true`), the
     typed text stays untouched in the `TextFieldState`, the header updates to *"Edit message ·
     Needs a connection"* (`chat_composer_editing_offline`), and both the Save button
     (`ComposerIcon.Save`) and hardware `Enter` submission are disabled until connectivity returns
     (or the user cancels the edit).
   - **`MessageDeletionDialog` ("Delete for everyone" in Chat and Media Viewer):** while
     `canDeleteForEveryone` is `true` (the sender's own active message within 48 hours), the
     primary destructive button *"Delete for everyone"* stays in the top slot so button positions
     never shift under muscle memory (hiding it would promote *"Delete for me"* into the top red
     button). When `isOffline` is `true`, *"Delete for everyone"* is disabled
     (`MetoDialogAction(enabled = !isOffline)`) and the dialog body includes the reason paragraph
     *"Deleting for everyone needs a connection."* (`chat_delete_message_for_everyone_offline_reason`).
   - **Reactive connectivity & defensive ViewModel guards:** `isOffline` flows reactively from
     `ObserveConnectivityUseCase` into `ChatUiState` and `MediaViewerUiState`, so an open sheet,
     composer bar or deletion dialog enables and disables in real time as connectivity changes.
     `ChatViewModel` (`startEdit`, `saveEdit`, `deleteMessage`) and `MediaViewerViewModel` (`delete`)
     also guard against offline execution directly, keeping the edit or dialog intact and reporting
     `MessageError.Network` if an action arrives in a race with a lost connection.

### 7. UI
- **Amended 2026-11-08** — a long press opens the message's menu *on its bubble* instead of a
  bottom sheet, and that menu is the app's own `MetoDropdownMenu` (`core:designsystem`): pill
  rows, not a card of its own. Its first pill is the header, holding a strip of quick reactions
  (WhatsApp's familiar `+` at its end); one pill per action follows (reply, forward, copy, copy
  link, star, edit, open in full screen, delete), disabled ones carrying their reason as a second
  line. Tapping anywhere outside — or Back — dismisses the menu.
- **The dismissal ends nothing.** The long press also starts the selection, and dismissing the
  menu must leave that selection intact, otherwise the menu would end the multi-select the user
  is in the middle of: tap outside and the message is still selected, tap others and they add up
  for a multi-message action (star, delete from `MessageSelectionTopBar`). Opening the menu
  therefore dispatches `ChatAction.OpenMessageActions` on its own channel
  (`MessageCallbacks.onOpenMessageActions`), apart from the rows' channel (`onChatAction`), which
  is the one that ends the selection because a row chosen there was chosen for one message.
  `MessageActionsSheet` is gone; `MessageActionsMenu` replaced it.
- **The bar is for a batch.** A single selection is not one: the message's own menu already holds
  copy, star, edit and delete, so `MessageSelectionTopBar` shows only the close button, the count
  and the `⋮` button that reopens that menu. Two or more messages get two buttons, star and delete,
  and a `⋮` menu (`MetoDropdownMenu`) of their own for what is about the whole batch — today Copy
  selection, drawn only when something in the batch has text. Copy is not a button of its own in
  either case; it is a row of a menu. The count is a tinted glass pill (`SelectionCountPill`, as
  wide as its text and never wider), the same material as the rest of the chat's chrome.
- *Why not the picker in the card:* the searchable `ReactionEmojiPicker` keeps its field, and a
  field in a popup window fights the keyboard (the window is not resized by the IME). `+` therefore
  hands the message to `ReactionPickerSheet` — the same glass bottom sheet, now carrying only the
  picker — and the menu waits behind it, since both read one `MessageActionsUi` (R-NAV-16).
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

**Decision — transport:** A forward is a message the forwarder sends into a conversation of their
own: a fresh `client_id` and a copy of the source content, with none of the source's own history —
no reply quote (the quoted message may not be readable in the target, so the copy stands alone),
no edit time, no reactions, no star and no poll votes. Which of two paths runs is the content's
decision, made in `forwardDraftOf` (`core:domain`), not the caller's:

- **No file** — `text`, `location`, `poll`, `sticker(bundled)`: the server copies the stored row in
  one round trip through `forward_message(p_source_message_id, p_target_conversation_id,
  p_client_id)` (`20261029120000_forward_message.sql`). The copy is exact — a location keeps its
  point and label, a poll its question (the body), its options in their order and its `multiple`,
  a bundled sticker its id — and nothing is uploaded. The RPC validates that the caller is signed
  in (`MC401`), that the ids are there and the `client_id` is not already used for another
  conversation (`MC008`), that the caller is in the target (`MC007`) and in the source's
  conversation (`MC011`), and that the source is not a tombstone, not a membership event and not a
  message that carries a file (`MC010`). A blocked direct chat is refused by the
  `messages_refuse_blocked` trigger on the insert (`MC017`), the way `send_message` is: blocks are
  enforced by triggers, not by the code that writes the row (§8.3). Because the copy is a plain
  `messages` row it also inherits everything a send inherits — `handle_message_inserted` moves the
  conversation's last activity and signals its participants, and `handle_message_notification`
  pushes it.
- **A file** — `image`, `multi_image`, `video`, `audio`, `audio_file`, `document`,
  `sticker(uploaded)`: the app reads the source bytes (`DownloadMediaUseCase`, which returns a file
  the device already holds at once) and sends them again as a `MessageDraft` through
  `SendMessageUseCase`, so the target conversation gets **its own object** in its own folder
  (`<target>/<forwarder>/<client_id>/`). The caption, an album's order, a voice note's length and
  waveform and the name a document or audio file was sent with all travel; a video's poster frame
  is read again from the copy and a trim is not carried over.

Three ways of moving a file were weighed (senior Kotlin & backend-architect perspective):

1. *Same path + RLS* — reuse the original `storage_path` in the new `message_attachments` rows, so
   one object serves both chats (one download, ADR 0014). **Rejected:** `message_attachments`
   carries `unique (storage_path)` — "one row per file" (§8.3, ADR 0003) — so the copy violates it;
   dropping the constraint would also change what "delete for everyone" means (the source's cleanup
   could no longer remove bytes another conversation references), weaken `send_message`'s
   reused-file refusal, and need the Storage read policy widened with a per-object reference lookup
   that has no index to use. Too much schema and semantics for a first version.
2. *Server-side Storage copy* — `storage.copy` into the target's folder. **Rejected:** the bytes
   live in S3 behind the row, so a SQL-level copy is not something a `security definer` function can
   do reliably, and the destination would still have to satisfy the upload policy's folder rule.
3. *Client download → re-upload* — **chosen.** It reuses the send path whole: `verified_chat_media`
   and the Storage policies stay as they are, one attachment row stays one file, the copy is queued
   in the outbox when the device is offline (R-OFF-5), retries keep their `client_id`, and deleting
   the source later deletes only the source's own bytes. The cost is bandwidth and storage — a
   forwarded photo is uploaded once more — which is the price every messenger that treats a forward
   as an independent copy pays.

**Offline:** the two paths differ, and both follow the rules as written. A forward the server
copies depends on the server's current state, so it is online-only and fails at once with
`MessageError.Network` (R-OFF-10, like edit/delete/react). A forward that carries a file is a send,
so it is queued in the outbox and delivered when the connection returns (R-OFF-5) — the picker says
"Forwarded to <chat>" as soon as the copy is on its way, and the target chat shows its progress or
its failure, exactly like a message composed there.

**Provenance:** the copy carries no "Forwarded" marker and no `forwarded_from` column: it is a
message the forwarder sent, with the same fidelity as one they composed. Adding a marker later is a
nullable column plus a bubble label, and does not disturb anything decided here.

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
  **existing conversations** (direct + groups, paged, offline-first). The list under the search box
  is the chat list, so an archived chat is not in it — but a chat the user archived is a target like
  any other, and a picker that could not reach one would answer "No chats found" for a name that
  exists. A term therefore asks **both** lists the Chats tab has (`ConversationList.Chats` and
  `ConversationList.Archive`, two `ConversationSearchController`s over the same debounced query,
  ADR 0033): the chats' matches come first and the archived ones after them, each archived row
  saying "Archived" in its second line. Only the chats' refusal of a term is reported — one
  question is not answered with two toasts — and either refusal wears the retry footer. Presence
  dots are deliberately left out: the picker answers "where to", not "who is around".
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
  (§11.7 — screens do not double-tick). That confirmation carries one action, **"Open"**
  (`MetoToastAction`, R-COMP-43: feedback about a state change the row itself cannot show is a toast
  with the way back), which opens the chat the message reached — `MetoToaster` grew an overload for
  it, since the app-wide host is the only one still composed after the sheet closed. A refusal keeps
  the sheet open, releases the row and is worded by `messageErrorText` in the sheet's own host.
  Tapping twice forwards once (the ViewModel holds the target in flight, R-FB-6); the row is
  released whichever way the forward ends, so a sheet that ever stayed open would not stay spinning
  and deaf to taps. Forwarding into the *same* chat is allowed (notes to self).
- *Empty states:* no chats yet → "No chats yet" + "Start a chat first, then forward to it from
  here."; no match → "No chats found" + "Try a different name.". No "New chat" CTA: starting a chat
  lives in `feature:contacts`, and reaching it from here would invert the module graph — the copy
  says what to do instead.
- *Accessibility:* the tile is the button (`Role.Button`) and names the chat, its second line says
  the handle or the member count, and the arrow is decorative (`contentDescription = null`) so a
  row is not announced twice; the avatar is 48 dp (`MetoSpacing.touchTarget`). An untitled group is
  worded by the row (`chat_group_untitled`), never by the data (R-LANG-3).
- *Compose & performance (senior CMP dev):* one `StateFlow<ForwardUiState>` (`ImmutableList`,
  `WhileSubscribed(5s)`, `collectAsStateWithLifecycle`), built from four combined streams — the
  stored chats and the two searches, plus one `Environment` (`combine` stops at five typed
  parameters, so connectivity, pager status and the forward in flight are gathered into it, as the
  chat list gathers its own). The lazy list has stable keys (`conversationId`) and `contentType` per
  row kind, placeholders while the first page is unknown, `LoadMoreNearEnd` + `LoadMoreFooter` that
  stop autoloading after `Failed` (R-PAGE-6), and — because a first page shorter than the sheet has
  no end to scroll to — the prefetch `GroupFriendPickerEffects` uses: while fewer than
  `LOAD_MORE_THRESHOLD` rows are listed and another page is there, it is asked for once. The
  ViewModel holds no `Navigator` (R-NAV-5/6) and reads no `Clock`; connectivity reaches the state as
  the **flow**, not as the field that would say "offline" for the first frames (the field is only
  read imperatively, to route "more" and the retry).
- *Edge cases:* an outgoing message that is not stored yet offers no Forward (no `messageId`);
  unsupported/system messages offer none either; a message the device does not hold answers
  `MessageNotFound` before the server is asked, and a tombstone that appeared since the sheet opened
  is refused by the policy the same way. A concurrent delete answers `MC011` → "This message no
  longer exists."; a blocked target answers `MC017` → the blocked copy; a file that cannot be read
  any more answers `FileUnreadable` and sends nothing. Offline, a forward that carries a file waits
  in the outbox like any send (R-OFF-5) and one the server copies fails at once with the network
  copy (R-OFF-10) — see *Offline* above.

**Decision — layering:** `ForwardMessageUseCase` (`core:domain`) has **one** call shape — the id the
route carries — and owns what has to be true before anything is sent: it reads the stored message
(`MessageRepository.storedMessage`, a device-database read, R-OFF-1), applies
`MessageActionPolicy.canForward` to what the user actually sees, and then routes: `forwardDraftOf`
answers `null` for a message with no file (the RPC copies it) or the `MessageDraft` for one that
carries a file, downloading what is needed on the way. A second, `Message`-taking overload was
dropped: nothing called it, and a policy that only runs on a path production does not take is not a
policy. `MessageRepository.forwardMessage` (`core:data`) owns the RPC and the `client_id` — one id
per forward, kept while its attempt fails so a retry asks for the message the first attempt stored
instead of storing a second copy, and a new one for a forward the user genuinely asks for again —
and writes the server's answer into the target's stored timeline **only while this device watches
that conversation**; otherwise the copy arrives with the page that opens it, because a lone row of a
timeline the device never paged would leave a gap in it (§8.8). Feature modules inject only use
cases (R-MOD-3/4); DTOs stay in `core:network`.

### 9. Custom emoji reaction picker

Users frequently react with emojis outside the six default quick slots (`🔥`, `🎉`, `🚀`, `💯`,
`🫡`, `🫶`, flags, skin-toned or ZWJ sequences). The database and RPC already support arbitrary
Unicode emojis:

- `public.message_reactions.emoji` checks `char_length(emoji) between 1 and 16 and emoji !~ '[[:space:]]'`.
- `public.set_message_reaction(p_message_id uuid, p_emoji text default null)` accepts any string
  passing that check without an allowlist.

Therefore **zero database migrations, Edge Functions or DTO changes are needed**.

**Client architecture & UX decisions:**
> **Amended 2026-11-08** (§7): the strip and the `+` now live in the card anchored to the bubble,
> and `+` hands the message to `ReactionPickerSheet` instead of expanding the picker inside the
> sheet. `QuickReactionBar` and the sheet's own Back handler are gone with it; the picker itself,
> its search, categories and offline rules are unchanged.
- *Quick strip + inline disclosure:* `QuickReactionBar` renders the six quick slots (`48dp` touch
  targets across a `360dp` narrow phone via seven equal-weight slots) followed by a circular `+`
  button that rotates `45°` into `×` in `graphicsLayer` (`fastSpatialSpec`). Tapping `+` expands
  `ReactionEmojiPicker` directly beneath `QUICK_REACTIONS` inside `MessageActionsSheet`, folding
  away the action rows cleanly without nested scroll conflicts or a second stacked dialog. System
  Back (`NavigationBackHandler`, `R-NAV-16`) hides the keyboard and collapses back to the action
  rows before dismissing the sheet.
- *Active custom reaction visibility:* `MessageActionPolicy.quickReactionsFor(selectedReaction)`
  keeps `QUICK_REACTIONS` verbatim when no reaction or a default quick reaction is active, and
  replaces slot 6 with canonical `selectedReaction` when the viewer reacted with a custom emoji,
  keeping it visible and one-tap removable directly from the collapsed strip.
- *Optimistic zero-latency reactions & FIFO per-message serialization:* `OfflineFirstMessageRepository.setReaction`
  applies the reaction immediately to local SQLite (`Message.withReaction`) at frame 0 and rolls
  back cleanly via `restoreUnlessChanged` if the RPC fails, while `ChatViewModel.toggleReaction`
  serializes concurrent taps per message with a FIFO `Mutex` so out-of-order HTTP responses can
  never overwrite newer reactions on the server.
- *Honest offline UI (`R-OFF-10`, `R-COMP-20`):* `resolveReactionBarState(isOffline)` disables
  `QuickReactionBar`, `MoreReactionsToggleButton`, and `ReactionEmojiPicker` in place (`0.38f`
  alpha in `graphicsLayer`, zero false haptic confirmation) and displays
  `chat_actions_react_offline_reason` (*"Reacting needs a connection."*) while keeping any open
  picker or typed search text intact across transient disconnects.
- *Account-scoped recent reactions:* `OfflineFirstMessageRepository` records non-null canonical
  reactions under `metadata` key `recent_reactions:<userId>` (MRU deduplicated, capped at 24,
  cleared on sign-out with the account database per `R-OFF-6`) and exposes them via
  `ObserveRecentReactionsUseCase`.
- *UAX #29 single-grapheme validation, VS16 canonicalization & 100% Unicode coverage:*
  `EmojiGraphemeParser` (`core:domain`) canonicalizes text-default BMP symbols (`❤` -> `❤️`) and
  splits emoji input along Unicode RGI extended-pictographic / ZWJ / skin-tone / flag / keycap /
  tag boundaries, preventing multi-emoji strings (`"🔥🔥"`, `"🇹🇷🇦🇿"`) from smuggling into a single
  reaction chip while splitting pasted multi-emoji strings into individual selectable tiles inside
  `ReactionEmojiCatalog.resolve`. Curated RGI entries span eight browseable categories (`Smileys`,
  `Hands & people`, `Hearts & symbols`, `Nature`, `Food & drink`, `Activities`, `Travel & objects`,
  `Flags`) plus `Recent`, paired with human-readable CLDR names for screen readers (`R-COMP-28`).

## Consequences

- A deleted message keeps a row forever (until the conversation is deleted); the cost is tiny.
- Stored messages converge with the server on the next refresh after a change signal; there is no
  per-message realtime payload (signals stay refresh hints, ADR 0002).
- Room schema v2 adds `reply_json`, `edited_at_micros` and `reactions_json`; its migration clears
  the cached messages and paging state (they are downloaded again) and keeps the outbox.
