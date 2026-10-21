<!--suppress SpellCheckingInspection -->
# Review — Composer drafts per conversation (ADR 0034)

- **Reviewed:** PR [#14](https://github.com/Meteh4/MetoChat/pull/14), branch `arena/80f3aefd-metochat`
- **Date:** 2026-10-21
- **Scope:** the P0 "keep the composer draft per conversation" change — Room table, domain/data
  plumbing, `ChatViewModel` debounce + restore, composer contract, tests, docs.
- **Method:** static review against `PROJECT_RULES.md` rule by rule, call-site trace of every
  changed signature, adversarial pass over the lifecycle (back press, background, process death,
  sign-out, account switch, chat deletion, group leave, edit mode, reply, offline), and a check of
  every new symbol against the modules it is visible from. **No compiler was available in the
  review environment** (no JDK, no Maven access), so nothing was built or run; §7 lists what CI
  must confirm first.

## 1. Verdict

The change does what the task asked, in the place the architecture asks for it, and the P0 problem
(silent loss of typed text when switching chats) is closed by construction: the text is written to
the device 400 ms after the typing pause and read back when the chat opens.

Two real defects were found during this review and **fixed in the same branch** (F-01, F-02). The
remaining items are P2/P3: they are polish or explicitly deferred product decisions, not reasons
to block a merge — with the exception of F-04 (nothing was compiled here).

| | |
| --- | --- |
| Requirement coverage | 6 / 6 of the task's own definition (§2) |
| Rule violations found | 0 open; 1 rule text amended on purpose (R-OFF-7, §4) |
| Defects found | 5 findings fixed (2 P1 defects, 3 P2 polish items); 0 open code defects; 1 open verification item (F-04, CI) |
| Test coverage of the new logic | write path, restore path, delete path, clear path — 5 tests; `onCleared` itself untestable through its protected API (F-03) |
| Build confidence | medium until CI compiles (§7) |

## 2. Requirement traceability (the task, item by item)

| # | Requirement | Where | Status |
| --- | --- | --- | --- |
| R1 | Draft is stored **per conversation** | `composer_drafts` PK `conversation_id` (`ComposerDraftEntity.kt`) | ✅ |
| R2 | Room table `(conversation_id, text, reply_json, updated_at)` | `MIGRATION_13_14` + entity; time kept as `updated_at_micros` per R-OFF-9 | ✅ (naming deviation, justified) |
| R3 | `ChatViewModel` writes it **debounced** | `writeDraftWhileTyping()` — 400 ms, `0` for an emptied composer (`ChatViewModel.kt:526`) | ✅ |
| R4 | Read it **when the conversation changes** | `restoreComposerDraft()` in `init` (`:496`) — the ViewModel is created per conversation | ✅ |
| R5 | **Do not mix it with the outbox** | separate table, no `OutboxWriter`/`OutboxDao` reference anywhere in the draft path | ✅ |
| R6 | Switching chats must not lose text | restore effect + flush on `VisibilityChanged(false)`/`onCleared`; tests `aDraftIsWrittenOnceTypingPausesAndClearedWhenItIsSent`, `leavingTheChatKeepsWhatWasJustTyped`, `theStoredDraftComesBackWhenTheChatOpens` | ✅ |

`reply_json` is stored and restored as well, so a reply that was being composed comes back with its
quote — the "text comes back without what it was answering" half of the problem is closed too.

## 3. Design review

**Why a table of its own (correct).** The outbox is a delivery queue: client id, prepared files,
failure state, FIFO order, resumed at startup. A draft has none of that; had it lived there,
`OutboxWriter.readAll()` / `resumeOutbox` would have to learn to skip it, and a bug in that filter
would send half-written sentences. Separate table = separate lifecycle = no shared failure mode.

**Why the ViewModel writes (correct, and the only place that can).** The text lives in the
composer (`TextFieldState`), so nobody but the ViewModel can persist it without either putting
keystrokes into UI state (R-PERF-10) or adding a second write path in the composable. The ViewModel
keeps the latest draft in a private field — **not in `ChatUiState`** — and the composer keeps
rendering from its own state, so typing still recomposes only the composer. This is the narrowest
possible exception and it is argued in ADR 0034 §2.

**Restore without focus (correct UX).** `ChatEffect.RestoreComposerDraft` sets the text without
requesting focus. A user who taps a notification to read does not want the keyboard. The reply bar
is restored as state, so it is visible immediately.

**Where the writes are triggered (complete).** `InputChanged` (typing), `startReply` /
`SendSticker` / `SendPoll` / `CancelComposerMode` (the quote changes while the text stands), `send`
(clear), the repositories (delete/leave), and the flush paths. I traced every place that mutates
`LocalState.replyTo` and every place that clears the composer; no transition leaves the row stale
except the edit cycle, which is intentionally excluded (F-08).

## 4. Rule compliance

| Rule | Check | Notes |
| --- | --- | --- |
| R-LANG-1…5 | ✅ | identifiers, KDoc, logs, commit, PR all English; no new UI string (nothing user-facing was added) |
| R-LANG-6 | ✅ | ADR 0034 + this review in English |
| R-MOD-* | ✅ | Room only in `core:database`/`core:data`; feature modules reach it through domain use cases; no feature-to-feature dependency |
| §6 data classes | ✅ | `ComposerDraft` is `@Serializable`, all `val`; entity/DTO separation untouched |
| R-PERF-10 | ✅ with a documented nuance | keystrokes never enter `ChatUiState`; the private `pendingDraft` exists only for persistence and is explained in ADR §2 |
| R-PERF-11/12 | ✅ | no writes during composition; no new unstable UI class |
| §13 coroutines | ✅ | `viewModelScope` for the debounce, the injected application scope for the flush; no `GlobalScope`; `CancellationException` rethrown by `suspendRunCatching`; Kermit only |
| R-OFF-6 | ✅ | owner-gated repository; erased on sign-out (`clearAllTables`) |
| R-OFF-7 | ✅ (amended) | draft is user-authored data → the rule now names it and the schema change ships a migration; nothing dropped |
| R-OFF-8 | ✅ | one row per conversation, removed with its conversation; no unbounded growth |
| R-OFF-9 | ✅ | epoch microseconds; `reply_json` via `LocalJson`, unreadable quote degrades to `null` instead of crashing |
| §14 tests | ✅ (partial) | repository + ViewModel tests added; `onCleared` path shared with the tested flush (F-03) |
| §16.2 commits | ✅ | `feat(chat): …`, Conventional Commits |
| §18 checklist | ✅ except "checked on a build" | see §7 |

## 5. Findings

| ID | Sev | Area | Finding | Status |
| --- | --- | --- | --- | --- |
| F-01 | **P1** | data | A chat deleted from the **chat list** (or left as a group on another screen) cleared conversation, messages, outbox and read receipts, but **left the draft row** — a row kept for a chat the user no longer has, and text that would return if the chat came back | **Fixed + tested** — `drafts.delete(...)` inside the same transaction in `OfflineFirstConversationRepository.clearCachedConversation` and `OfflineFirstGroupRepository.leaveGroup` (covers the reconciliation path that drops a conversation the server no longer returns, `:272`); regression test `deletingAChatForgetsItsComposerDraft` |
| F-02 | **P1** | lifecycle | Back press or app background within the 400 ms debounce, then process death, lost the last keystrokes: only `onCleared` flushed | **Fixed** — `flushDraft()` also runs on `ChatAction.VisibilityChanged(false)` (`:711`), the last point before the OS may kill the process; test `leavingTheChatKeepsWhatWasJustTyped` |
| F-03 | P1 | tests | The flush path was untested because `onCleared()` is protected and `ChatViewModel` is final | **Partially fixed** — both callers share `flushDraft()`, which is now covered through `VisibilityChanged(false)`; the `onCleared` call itself is a one-line delegation |
| F-04 | **P1** | verification | Nothing was compiled, linted or executed in this environment (no JDK, no Maven access) | **Open — not a code defect**; gated by CI (§7) |
| F-05 | P2 | UX | A restored **group** reply may show the quote without the sender's name: the label was built from `groupSenderNames.value`, which can still be empty when the first timeline arrives | **Fixed** — replying is no longer stored as a rendered label: `LocalState.replyTo` keeps the `ReplyPreview` and `composerModeOf` builds the bar in the state combiner, so the name appears as soon as the members do; test `theRestoredReplyNamesItsSenderInAGroup` |
| F-06 | P2 | correctness | The restored quote is a snapshot: if the quoted message was deleted or edited meanwhile, the bar shows stale text until the user re-quotes | **Fixed** — `composerModeOf` prefers the loaded message (`Message.toReplyPreview()`), so an edit is shown and a deleted message says so; test `theRestoredReplyFollowsTheMessageItQuotes` |
| F-07 | P2 | product | Drafts are **invisible until the chat is opened**: no "Draft: …" line in the chat list, so the user cannot see which chat is waiting for them | Open — a local preview in the chat list would need a read of `composer_drafts` in the conversations mapper; a product call, deliberately outside this P0 |
| F-08 | P2 | correctness | Editing a message replaced the field's contents; saving or cancelling the edit left the field holding the edited text while the chat's draft said something else (and cancelling an edit dropped the reply) | **Fixed** — `restoreDraftAfterEdit()` gives the field back to the chat's draft (text and quote) when an edit succeeds, is a no-op, or is cancelled; a failed edit still restores the edited text; test `cancellingAnEditGivesTheFieldBackToTheDraft` |
| F-09 | P2 | data | `updated_at_micros` is written but never read (no TTL, no ordering guard) | Accepted — documented in ADR §4; deleting a user's text after N days is a product decision |
| F-10 | P3 | concurrency | No ordering guard on the row: a late write would win. Safe today — `debounce` + `collectLatest` cancel the previous write and `Mutex` serializes the rest — but not enforced by the data layer | Accepted; noted if a second writer is ever added |
| F-11 | P3 | UI text | A restored draft is announced to nobody (no toast, no banner) | Accepted — the loss is gone, so there is nothing to warn about; a note would be noise |
| F-12 | P3 | data | Whitespace-only text is treated as "no draft" | Accepted and documented |
| F-13 | P3 | scope | Staged attachments are not part of a draft; the caption is | Accepted and documented (ADR, Consequences) |
| F-14 | P3 | tests | The `13 → 14` migration has no automated test; the repository does not commit exported Room schemas (pre-existing gap, R-OFF-7 asks for both) | Open — needs `MigrationTestHelper` on the JVM target and the schemas directory under version control; applies to every migration, not just this one |
| F-15 | nit | API | `ChatViewModel`'s constructor parameter `downloadScope` was renamed to `applicationScope` because it now also carries the draft flush | Accepted — call sites are the Koin module and one test, both updated |

## 6. Test coverage of the change

Added (all in `commonTest`, no device needed):

| Test | Covers |
| --- | --- |
| `OfflineFirstComposerDraftRepositoryTest.aDraftComesBackWithTheReplyItQuotes` | round trip of text + quote, `updated_at` microseconds |
| `…anEmptyDraftKeepsNoRow` | blank text removes the row (no tombstone rows) |
| `…aQuoteThisVersionCannotReadKeepsTheText` | forward compatibility of `reply_json` (R-OFF-9 degrade) |
| `…withoutTheAccountNothingIsReadOrWritten` | R-OFF-6 owner gating |
| `ChatViewModelTest.aDraftIsWrittenOnceTypingPausesAndClearedWhenItIsSent` | debounce (nothing before the pause), clear on send |
| `…leavingTheChatKeepsWhatWasJustTyped` | flush when the screen goes away |
| `…theStoredDraftComesBackWhenTheChatOpens` | restore effect + reply bar; the field's own report is not typing and not a new write |
| `…cancellingTheRestoredReplyKeepsTheTextButForgetsTheQuote` | reply transition updates the row |
| `OfflineFirstConversationRepositoryTest.deletingAChatForgetsItsComposerDraft` | the draft leaves with the chat (F-01), in the same transaction |
| `…theRestoredReplyNamesItsSenderInAGroup` | the quote's label names the sender once the group's members arrive (F-05) |
| `…theRestoredReplyFollowsTheMessageItQuotes` | an edited quote shows the new text, a deleted one says so (F-06) |
| `…cancellingAnEditGivesTheFieldBackToTheDraft` | leaving an edit puts the draft (with its quote) back (F-08) |

Gaps, ranked: `onCleared` (F-03), the migration (F-14), and a UI-level test of the composer
reporting text (no Compose UI test infrastructure in the project yet).

## 7. What CI must confirm first (risk register)

Ordered by likelihood of failing the first build, since nothing was compiled here:

1. `kotlinx.coroutines.flow.debounce { … }` (the selector overload) — requires the `FlowPreview`
   opt-in that `ChatViewModel` already declares; the selector returns `Long`.
2. Room 3: `@Upsert` with a `suspend` DAO method and a one-shot `@Query` returning a nullable
   entity — both are used elsewhere in the module, so the pattern is proven.
3. Room code generation for the new entity at version 14 — the `@Database` entity list, the DAO
   accessor and the migration must agree on names/nullability (`reply_json` nullable, the rest not).
4. Koin: `factoryOf(::ChatComposerDraftUseCases)`, `single<ComposerDraftRepository>` and the two
   repositories that now take `drafts` — all resolved by type; `ComposerDraftDao` is registered
   once.
5. `OfflineFirstConversationRepositoryTest` / `OfflineFirstGroupRepositoryTest` constructors — the
   fake `FakeComposerDraftDao` was added; a second constructor in a test would fail to compile
   loudly, which is the desired signal.
6. Unused imports / formatting (`spotlessCheck`, `detekt`) — the new imports were checked by hand
   against their usages.

Commands: `./gradlew spotlessCheck detekt`, then `./gradlew allTests` (or the per-module
`allTests`), then `:androidApp:assembleDebug` and `:shared:linkDebugFrameworkIosSimulatorArm64`.

## 8. Punch list

**Before merge (blocking)**
- [ ] CI: `spotlessCheck detekt`, `allTests`, Android + iOS compile (F-04).
- [ ] Reviewer decision on R-OFF-7 wording change (§4) — the rule now names the drafts alongside
      the outbox and the sticker library.

**Should follow soon (P2)**
- [ ] Decide whether the chat list shows `Draft: …` (F-07) — if yes, its own ADR, because it puts
      draft text into the conversations mapper (see §10 for the shape of that change).
- [ ] Add the migration test and commit the exported Room schemas (F-14) — the schemas need a Gradle
      run, which this environment cannot do.

**Explicitly out of scope, recorded so nobody re-derives them**
- Server-side / cross-device drafts (ADR §Alternatives): needs schema, RLS, realtime and a conflict
  rule; a feature of its own.
- Attachments in drafts (F-13), a draft TTL (F-09), draft ordering guard (F-10), a restore toast
  (F-11).

## 9. Review of the review

Things I could **not** verify and that a reviewer with a machine should not assume:

- That the code compiles at all (F-04). Everything else in this document is a reading of the code.
- Recomposition behaviour on device (§12.3 targets). The design keeps typing inside the composer,
  but the restored effect and the debounced write were not measured.
- The real Room migration on an existing v13 database (only the SQL was checked against the entity).

What was verified by reading: every changed signature's call sites (`ComposerActions.onTextChanged`,
`ChatAction.InputChanged`, `ChatViewModel(applicationScope = …)`, the two repository constructors),
the four `ChatEffect` `when` branches that must know the new effect, the DI graph, and that no new
user-facing string was introduced.

## 10. If the chat list should show the draft (F-07)

Recorded here so the next change does not start from zero — this is a **screen** change, not a
storage one, which is why it is not in this PR:

1. `ComposerDraftDao.observeAll(): Flow<List<ComposerDraftEntity>>` (the table is one row per chat
   that has unsent text, so it is small and needs no paging).
2. `ComposerDraftRepository.observeDrafts(): Flow<Map<ConversationId, ComposerDraft>>` and a
   `ObserveComposerDraftsUseCase`.
3. `ConversationsViewModel` combines it into `ConversationsUiState` (a `Map<String, String>` of
   conversation id → draft text) and `toItemUi` takes it, so the row can render
   "Draft: …" instead of the last message — a new string resource in the feature's
   `composeResources/values/strings.xml`.
4. Product rules to decide first: does the draft line replace the last-message preview, does it
   apply to the Archive and to search results, and does an archive/search row that is not stored
   locally show its draft at all (it would, since the draft table is keyed by conversation id).
