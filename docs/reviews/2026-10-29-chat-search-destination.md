<!--suppress SpellCheckingInspection -->
# Conversation Search Destination — Review

> **Historical review (ADR 0087, 2026-12-27).** End-to-end encryption was removed (plaintext messaging); statements below about encrypted/sealed chats describe the removed design and the dated review's context, not current behaviour.


- **Date:** 2026-10-29
- **Decision:** [ADR 0055](../adr/0055-conversation-search-destination.md)

## Four-perspective review

- **UI:** Reuses the existing glass search bar, result cards, scope captions, empty/error states
  and list spacing. A private sibling backdrop and safe-area/IME insets retain the floating chrome.
- **UX:** Chat menu and contact info lead to the same conversation-scoped screen. Back returns to
  the chat without changing its scroll target; choosing a result returns to and highlights that
  message through the existing jump mechanism. Keyboard dismissal keeps the result visible.
  Loaded-only encrypted history remains explicitly scoped, not presented as full-history search.
- **Compose Multiplatform:** Navigation 3 route and polymorphic serializer registration, Koin
  route-scoped ViewModel, lifecycle-aware collection, immutable UI contract and existing components.
  Search no longer participates in the chat's aggregate state mapping or composition branches.
- **Kotlin / security:** Small explicit use-case dependencies; cancellable query jobs with a
  cancellation check before publishing; injected off-main mapping/filtering dispatcher; shared,
  bounded, account-scoped mutex-protected ciphertext opening without cached ViewModel callbacks.
  Security is checked before each request; raw ciphertext forces on-device search.

## Verification

- `git diff --check`: passed.
- `tools/design-system-reuse-check.py`: passed; no new Material widgets.
- Tree-sitter syntax checks: changed production files and new contract/screen/ViewModel pass.
  The pre-existing parser limitations in `ChatViewModelTest` remain (not Kotlin compilation).
- Search tests migrated to the new ViewModel: plaintext pagination, empty term, explicit retry,
  local encrypted/offline search and rich link-preview snippets. Added cold local failure/retry,
  live deletion refresh, chat navigation-only behavior, shared opener identity, account isolation
  and bounded opener retention tests.
- **Gradle compile/unit tests could not run:** no Java/JDK in the sandbox. Added/migrated tests
  are not claimed to pass until executed on a configured machine.

## Device/build follow-up

Run `:feature:chat:impl:jvmTest` and platform builds. Verify direct-chat/group search, contact-info
entry with and without a chat underneath, Back and system Back, restored route, draft/scroll
preservation, older-result paging and highlight, offline errors/retry, loading-only scope captions,
account switching and trust-key changes. Profile large loaded histories on Android/iOS; no runtime
performance improvement has been measured here.
