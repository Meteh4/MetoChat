<!--suppress SpellCheckingInspection -->
# Chat Search Restoration — Review

> **Historical review (ADR 0087, 2026-12-27).** End-to-end encryption was removed (plaintext messaging); statements below about encrypted/sealed chats describe the removed design and the dated review's context, not current behaviour.


- **Date:** 2026-10-29
- **Decision:** [ADR 0054](../adr/0054-encrypted-chat-device-search.md)
- **Scope:** Restore the missing **Search messages** action without sending encrypted-chat queries
  to the server.

## Where it disappeared

The feature was introduced in `455f3bb4` (`feat(chat): search the messages of a chat from the
overflow menu`). It was not deleted file-by-file. `8c125b23` (`feat(e2ee): keep the chat's links
and searches on the device, and name its last message`) later added three gates:

- `ChatScreen` passed `canSearch = !state.isEncrypted`;
- `ChatTopBar` hid the overflow item when `canSearch` was false;
- `ChatViewModel.openSearch()` returned early for encrypted chats.

The reason was real: `search_messages` matches plaintext body/link metadata, while an E2EE row
stores ciphertext. Restoring only the menu would have produced a server query that cannot match
the sealed history.

## What was restored

- The overflow action is available again in every chat.
- Plaintext chats keep the existing server search, pagination, retry and offline error.
- Encrypted chats search the already opened timeline on the device through `LocalMessageSearch`.
  The query never reaches `search_messages`.
- `MessageSearchText` centralizes readable snippet/matching text and skips deleted, unsupported
  and still-sealed rows.
- The existing search bar, result cards, highlighting, clear/close and jump-to-message flow are
  reused.
- Encrypted search shows an on-device scope caption. If older messages can still be loaded, the
  caption and empty/hint copy say the search covers loaded messages only.

## Four-perspective assessment

### Senior UI Designer

The restored action uses the existing overflow menu and glass search bar; no new screen or local
chrome was introduced. The on-device scope uses `MetoSectionCaption`, and the encrypted search
preview shows the loaded-only caption. The result cards and highlight remain unchanged.

### Senior UX Designer

The action is discoverable again. The important distinction is honest scope: encrypted search is
not presented as a full server-history search. When older history is not loaded, the user is told
to load older messages in the chat and search again. Plaintext search keeps its existing offline
error instead of silently searching a partial cache.

### Senior Compose Multiplatform Developer

The change stays in the existing MVI contract. `ChatSearchUi` carries `isLocal` and
`localHistoryLimited`; the screen renders the same components. The searchable plaintext is the
in-memory opened timeline already produced by `SealedTimelineOpener`, not a new persisted index.
The local filter runs through the ViewModel's mapping dispatcher.

### Senior Kotlin / Security Developer

The encrypted path does not call `SearchMessagesUseCase`, so the query is not handed to the remote
data source. No plaintext search index, query log or database column is added. Tests cover the
pure matching text, local ordering/filtering, and the ViewModel's encrypted offline path with zero
remote search calls.

## Verification

- `python3 tools/design-system-reuse-check.py` — passed.
- `git diff --check` — passed.
- Compose resource XML parsed successfully.
- Tree-sitter Kotlin syntax parse passed for the changed production Kotlin files and new tests.
  The existing `ChatViewModelTest.kt` already has tree-sitter grammar errors on HEAD; the added
  tests were reviewed separately.
- Gradle compile/tests could not run in this sandbox because no Java/JDK is installed.

## Remaining checks

Run `:core:domain:jvmTest`, `:feature:chat:impl:jvmTest`, Android host tests and iOS simulator
tests. On a device, verify encrypted search with loaded and unloaded older history, offline mode,
key-change/decryption failure, result jump, and screen-reader announcement of the scope caption.
