<!--suppress SpellCheckingInspection -->
# ADR 0055: Conversation search owns a destination

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.


- **Status:** Accepted
- **Date:** 2026-10-29
- **Supersedes:** ADR 0054 §Decision 5 (embedded search UI), not its encryption or coverage policy.

## Context

Message search was embedded in `ChatScreen` and `ChatViewModel`. Results replaced the message
list rather than drawing both lists, and query matching was already debounced/off-main. However,
search results were mapped inside the chat's aggregate state, coupling them to presence, typing,
composer and timeline updates. The user requested an independent screen like Starred Messages.

## Decision

- `ChatSearchRoute(conversationId)` is a serializable Navigation 3 route, registered in the chat
  API serializer module. No query, result list or message-jump id is persisted in the route.
- `ChatSearchViewModel` owns query cancellation, results, pagination, retry and result mapping.
  It depends only on conversation/message observation, search, decryption and security use cases,
  the opening cache, clock and injected dispatcher. It starts no composer, presence, typing,
  sticker, media-download or read-receipt observers.
- `ChatSearchScreen` reuses `ChatSearchBar` and `ChatSearchResults` with a private sibling backdrop,
  safe-area/IME insets and lifecycle-aware collection. Raw keystrokes remain in `TextFieldState`;
  settled terms retain the existing debounce. Result selection hides the keyboard.
- Both the chat menu and contact info search action open the new destination. A selected result
  uses the existing ephemeral `ChatOpenIntents` jump, then pops to the existing chat (or opens it
  when absent), avoiding a duplicate chat entry. The chat keeps its scroll/draft state on Back.
- The account-scoped `ChatOpeningCache` also holds up to four `SealedTimelineOpener`s. Chat and
  search reuse an opener per conversation, so unchanged ciphertext is not decrypted twice and
  concurrent openings are serialized by the opener's mutex. The cache retains use cases, never
  ViewModels or UI callbacks; atomic state updates protect concurrent access. Account changes
  and signed-out reads discard the cache. Existing trust-change invalidation acts on that opener.
- Search observes the repository timeline directly, not the full mapped chat state. It can open
  from contact info or a restored route without an existing ChatViewModel. A warm cache seeds
  known plaintext; live repository emissions refresh it. Local results refresh after edits/deletes.
- Security is resolved before every request. A fresh raw timeline is required before routing a
  non-E2EE conversation to server search, and any ciphertext forces the local path. Timeline
  failures are surfaced with retry rather than leaving a cold local search spinning forever.
- Plaintext server pagination and explicit offline errors remain; encrypted queries never leave
  the device. Encrypted search still covers **loaded messages only**, explicitly labeled in UI.
  No plaintext index or query persistence is introduced.

## Consequences and limits

The chat no longer owns search state, jobs, result mapping, search-field focus or search-list UI.
An opaque full-screen destination allows lifecycle-aware chat state collectors to stop when hidden
(after their existing grace period). The chat ViewModel remains in the back stack, and its own
long-lived observers are not claimed to disappear. Search has a lightweight timeline subscription;
this is not a single globally shared mapped timeline. The bounded shared opener avoids redundant
cryptographic work while cached, without adding a persistent index or an unbounded global scope.

No measured frame-time, CPU or memory improvement is claimed. Profile Android/iOS navigation,
large loaded histories, screen transitions and account/trust changes before asserting one.
