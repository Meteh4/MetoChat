<!--suppress SpellCheckingInspection -->
# ADR 0034: Composer drafts — the half-written message waits where it was written

- **Status:** Accepted
- **Date:** 2026-10-21

## Context

The message field holds its text in the screen (`rememberTextFieldState()`, R-PERF-10): no
keystroke enters ViewModel state, so typing recomposes only the composer. The consequence is that
the text belongs to the destination: opening another chat — or the contact info, or the media
viewer for long enough that the chat is popped — destroys it. Users write something, get
interrupted, come back to the chat, and find an empty field. It is the everyday loss every
messenger treats as a bug, and it is P0 because it silently throws away what the user typed.

Two smaller pieces of the same state are lost with the text: **who the next message would reply
to** (a reply kept in the composer must come back with its quote, or the text returns without what
it was answering) and **when it was last written**.

What must not happen is a draft being mistaken for a message: the `outbox` table
([ADR 0004](0004-offline-first-pagination.md)) exists to deliver messages written offline, in
order, with prepared files and retries. A draft is not being delivered to anybody. Putting one
there would make `resumeOutbox` try to send a half-written sentence after a restart.

## Decisions

### 1. `composer_drafts(conversation_id, text, reply_json, updated_at_micros)`, a table of its own

One row per conversation, primary key `conversation_id`; `text` is the field exactly as it was
left (not trimmed — the next keystroke continues it); `reply_json` is the `ReplyPreview` the next
send would quote as JSON of the domain model (`LocalJson`, R-OFF-9), `null` when the composer is
not replying; `updated_at_micros` is when it was last written (epoch microseconds, R-OFF-9).

It is deliberately **not** a column of `outbox` or of `messages`, and the outbox never reads it:

- The outbox is a delivery queue (client id, prepared files, failure, send order). A draft has
  none of that, and `OutboxWriter.readAll()` would have to learn not to send it.
- A draft is not on its way anywhere: nobody sends it until the user does, while a message exists
  to be sent. Different lifetimes, different tables (SRP).
- The two have different failure rules: an unreadable outbox row is a lost message (kept, logged,
  retried), an unreadable draft is dropped quietly.

A draft is user-authored data that exists nowhere else, which is what R-OFF-7 asks a migration
for. Schema `13 → 14` (`MIGRATION_13_14`) creates the table and drops nothing; the outbox survives
it like every other migration. Sign-out and account switches erase the table with the rest of the
account's data (`clearAllTables`, R-OFF-6).

The row leaves with the conversation it belongs to: deleting a chat and leaving a group already
clear the stored conversation, its messages, its outbox and its read receipts in one transaction,
and the draft is deleted there too — one place, whichever screen asked for the deletion. A chat
that comes back after a newer message therefore comes back empty.

### 2. The draft is written by the ViewModel, after the typing pause

`ChatComposer` already reports every edit from `snapshotFlow { state.text }` (R-PERF-10).
`ChatAction.InputChanged` now carries the text, and the ViewModel:

- keeps **only the latest draft** in a private field — the text still never enters
  `ChatUiState` (R-PERF-10); the field is the single source of typing;
- publishes it to a `MutableSharedFlow` that is `debounce`d by **400 ms** and written by one
  coroutine, so a burst of keystrokes costs one row write, not one per character;
- writes an **empty** draft immediately (0 ms): a blank field with no reply has nothing to save,
  and the row is deleted at once.

The write path is serialized by a `Mutex`. When the screen goes away before the pause elapsed —
`VisibilityChanged(false)` (back press, another app) and `onCleared` — the last draft is flushed in
the **application scope**, which outlives the screen: a back press right after typing loses
nothing, and neither does a process killed in the background.

### 3. Reading happens when the chat opens, and does not steal the keyboard

`ChatViewModel` is created per conversation, so its `init` reads the row once — that is exactly
"the conversation changed". The text comes back through a new
`ChatEffect.RestoreComposerDraft(text)`, which sets the field **without focusing it**: the user
opened the chat (perhaps to read, perhaps from a notification), and a keyboard jumping up is not
what a restored draft should do.

The reply is restored as the `ReplyPreview` the next send uses — never as a rendered label. What
the bar above the field shows is computed where the screen state is built (`composerModeOf`), from
three things the restore cannot know yet: the signed-in user, the group's member names, and the
newest copy of the quoted message. So a draft restored before the members arrive still ends up
saying who is quoted, and a quote of a message that was edited or deleted meanwhile follows it
(the bar says "Message deleted" instead of text nobody can read) instead of freezing what the
message looked like when the draft was written.

The restore is reported to the composer, which reports its new text back; that first report is
recognized (it equals the restored text) and is neither typing nor a new draft.

### 4. Editing is not a draft, and what leaves the composer forgets its draft

- While the composer is in *edit* mode the stored draft is left untouched: the text in the field
  is a message being corrected, not something to come back to. Ending the edit — saved or
  cancelled — does not turn that message into a draft either: the field returns to the draft the
  chat already had (an empty one when it had none), so the composer never holds text the chat
  would not bring back.
- A successful send clears the draft at once; deleting the chat (from the chat screen or the chat
  list) and leaving a group delete it with the rest of the stored conversation.
- Cancelling a reply keeps the text and drops only the quote — the draft follows the composer.
- Drafts are **not** realtime and are **not** shared across devices: they never leave the device.
  A draft is the local continuation of a local field.

`updated_at_micros` has no TTL yet. It is written because it is the honest record of the row (when
it changed), and it is what a future cleanup or a "resume where you stopped" feature would need;
silently deleting a user's text after N days is a product decision nobody asked for.

## Consequences

- Switching chats, opening the contact info, closing the app or killing it no longer loses typed
  text; it comes back with its reply.
- One row write per typing pause, per chat that has unsent text; a few hundred bytes, no network,
  no background work.
- Zero change for delivery: the outbox, its order, retries, file preparation and the send
  pipeline are untouched.
- **Picked files are not part of a draft.** A draft is the text and the reply: staged photos and
  documents live in the composer of the screen and are not written to the device (they would
  double the outbox's file handling for something nobody asked for). Leaving with attachments
  staged keeps the caption and drops the files, which is what the field shows when the chat is
  opened again.
- The draft of a conversation is only as private as the device — like any other local data, it is
  erased on sign-out and belongs to one account at a time.
- Drafts of a chat that is deleted on another device linger on this one until the chat row is
  refreshed; they are invisible (the chat is not in the list) and are erased with the account.

## Alternatives considered

- **Keep the text in `ChatUiState`.** Would satisfy "it comes back" with no new table, but it puts
  keystrokes in ViewModel state: every character would rebuild the screen state and the message
  list, which R-PERF-10 and §12.3 forbid. Rejected.
- **A draft column on `outbox` or `conversations`.** See §1: a delivery queue and a per-participant
  chat row are the wrong homes for text that is neither being delivered nor a chat property.
- **Server-side drafts (like Telegram's cloud drafts).** Would survive reinstalls and sync across
  devices, but needs a table, RLS, realtime fan-out and a conflict rule for the same user typing on
  two devices — a feature of its own, not a P0 fix for losing text on this device. The local table
  is the smaller step, and a later ADR can add syncing on top of it.
- **Writing on every keystroke.** No debounce, no lost characters on process death — but a row
  write per character (flash wear, jank on slow devices) for text that is already in the field.
- **Focusing the field after a restore.** Teaches the user that opening a chat always opens the
  keyboard; refused on purpose (§3).
- **A TTL that deletes old drafts.** Silent data loss of the user's own writing; not asked for.
