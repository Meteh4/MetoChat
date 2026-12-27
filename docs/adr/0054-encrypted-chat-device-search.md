<!--suppress SpellCheckingInspection -->
# ADR 0054: Restore chat search with an on-device path for encrypted chats

> **Partially superseded (ADR 0087, 2026-12-27) — E2EE/MLS parts removed.** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). The parts of this ADR that describe sealed/encrypted content, keys, or MLS no longer describe current behaviour; the remaining decisions stand.


- **Status:** Accepted; embedded-screen decision superseded by [ADR 0055](0055-conversation-search-destination.md)
- **Date:** 2026-10-29
- **Supersedes:** The hidden-search-entry decision in ADR 0048 §2.6 and the encrypted-chat part of R-PAGE-8. Plaintext chat search is unchanged.

## Context

`455f3bb4` added chat search from the overflow menu. `8c125b23` later hid the entry in E2EE chats
and made `openSearch()` return early, because `search_messages` matches plaintext `body` / link
metadata and a sealed row has neither. The search bar, result cards, paging state and jump-to-message
flow were not deleted; only the encrypted-chat entry and execution path were disabled.

Removing the guard alone would restore a broken feature: an encrypted chat would send the user's
query to a server RPC that cannot match ciphertext, usually returning nothing. The restore must
keep the E2EE boundary intact.

## Decision

1. **Restore the entry for every chat.** The overflow menu always offers **Search messages**.
   `ChatTopBar` no longer has a `canSearch` gate, and `openSearch()` no longer refuses encrypted
   chats.
2. **Route by encryption state.** A plaintext chat keeps the existing `SearchMessagesUseCase` →
   `search_messages` server path, including failure/retry and pagination. An encrypted chat uses
   `LocalMessageSearch` over the timeline already opened by `SealedTimelineOpener`. The query is
   never passed to the remote data source.
3. **Search readable text only.** `MessageSearchText` centralizes the snippet/matching text: text
   body, captions, location label, poll question and unfurled link metadata. Deleted, unsupported
   and still-sealed rows do not match. The same snippet helper feeds the result card.
4. **Make the scope visible.** Encrypted search is labeled **On this device**. When the timeline
   can still load older messages, the caption says **loaded messages only**, and the empty/hint
   copy tells the user to load older messages in the chat before searching further back. This is
   not the forbidden silent offline fallback of a plaintext search.
5. **Reuse the existing screen.** The glass search bar, result cards, highlight, close/clear,
   keyboard focus and jump-to-message behavior remain. Local results are newest first and tapping
   one uses the same `pendingJumpMessageId` path.
6. **No plaintext at rest.** The searchable list is the in-memory opened timeline already used to
   draw the chat. No plaintext search index, query log or new database column is written.

## Consequences

- The missing menu action returns without weakening E2EE or sending encrypted-chat queries to the
  server.
- Encrypted search currently covers messages already loaded in the chat, not arbitrary server
  history. Full-history encrypted search remains an open item in ADR 0048 and would need a
  device-side ciphertext scan/index with an explicit cost and coverage contract.
- Plaintext chats keep server search and its existing offline error; the local path is not a
  fallback for them.
- R-PAGE-8 and ADR 0048 are updated so the rules describe the restored, scoped behavior.
