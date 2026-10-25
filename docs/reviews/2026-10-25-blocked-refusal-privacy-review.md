<!--suppress SpellCheckingInspection -->
# Review — Private refusal feedback for blocked messages (ADR 0029 §3)

- **Reviewed:** branch `arena/f60a8c8b-metochat`, base `cac8f3b`
- **Date:** 2026-10-25
- **Scope:** the blocking-feedback leak — [ADR 0029 §3](../adr/0029-contact-info.md) (amended),
  `core:model` (`MessageError`, `ConversationError`, `FriendError` KDoc), `core:domain`
  (`MessageRepository.forwardMessage` KDoc), `core:data` (`BlockedRefusal.kt`,
  `MessageErrorMapper`, `ConversationErrorMapper`, `FriendErrorMapper`, `BlockedRefusalMapperTest`),
  `feature:chat:impl` (`MessageErrorText`, `ChatScreen`, `ContactInfoMessages`, `ForwardMessages`,
  `strings.xml`, `MessageErrorTextTest`), `feature:contacts:impl` (`ContactsErrorMessages`,
  `strings.xml`, `ContactsErrorMessagesTest`).
- **Perspectives applied:** Senior UI designer · Senior UX designer · Senior Compose Multiplatform
  developer · Senior Kotlin developer. The change was requested by the
  `engineering-privacy-engineer` and `security-architect` lenses (§2, §7).
- **Method:** static review against `PROJECT_RULES.md` and
  `core/designsystem/COMPONENT_RULES.md`; a call-site trace of every `Blocked` branch and of every
  removed string accessor; an adversarial walkthrough of who learns what from a refusal; and four
  specialist passes (§6). **No compiler was available in this environment** (no JDK, no Gradle
  distribution — verified), so §9 records what CI must confirm on the first build.

---

## 1. Verdict

The "honest" refusal copy was the leak. A block is a one-directional, private decision — only the
blocker may read `user_blocks` — but `MC017` fires while **either** side has blocked the other, so
the message *"You can't message this user right now."* told the **blocked** person that the other
side had blocked them. Replacing every user-facing `Blocked` branch with the app's existing generic
failure wording, and moving the reason to an English, PII-free Kermit line, removes that disclosure
without touching the database, the outbox, the typed domain errors or any composable.

| Metric | Result |
| --- | --- |
| Task requirements (What / How / Why) | 3 / 3 (§3) |
| User-facing `Blocked` branches collapsed | 7 across 5 mappers (§4) |
| Block-specific strings left in resources | 0 (two removed, none added) |
| New dependencies / migrations / composables | 0 |
| Rule violations found | 0 (§5) |
| Findings closed | 6 (`F-01`..`F-06`, §7) |
| Regression tests added | 7 in 3 new test classes (§8) |
| Build confidence | High (all changed signatures and generated accessors traced; gated on CI compile, `F-07`) |

---

## 2. What leaked (the reason for this task)

1. **Server.** `20261025120000_user_relationships.sql` refuses a direct message, friend request or
   chat participant with `raise exception 'user_blocked' using errcode = 'MC017'` whenever
   `users_block_each_other(sender, other)` is true — in **both** directions (lines 140–141, 162–163,
   192–193). Group messages are unaffected.
2. **Domain.** `core:data` maps `MC017` to `MessageError.Blocked`, `ConversationError.Blocked` and
   `FriendError.Blocked`; the type is needed by the outbox (`failure_json`), by `isFatal` checks and
   by diagnostics.
3. **Presentation (the defect).** Six UI branches rendered a dedicated sentence that names the
   cause: `chat_error_blocked` = *"You can't message this user right now."* (chat effects, contact
   info, forward picker, message-error toasts) and `contacts_error_blocked` = *"You can't reach this
   user right now"* (add friend / create chat). ADR 0029 §3 called this "honest ... at the cost of
   hinting at the block" — the cost is a **privacy breach of the blocker's action**, and a safety
   one: a hint like that is exactly what turns a silent boundary into a confrontation.
4. **Contradiction inside the ADR.** §3 also promises "Only the blocker can read the row: the
   blocked user is never told", and the block dialog says *"They won't be told."* The honest toast
   made both statements false in the one place the other user can actually observe. The
   groups/conversations mappers were already generic; the chat and contacts surfaces were the
   outliers.

The `engineering-privacy-engineer` lens therefore asked for a **generic "couldn't be sent"** for the
sender and `Blocked` **in the log**; the `security-architect` lens added that the replacement must
not create a *new* oracle (§7, `F-03`).

---

## 3. Requirement traceability

| # | Requirement (task card) | Where | Status |
| --- | --- | --- | --- |
| R1 | **Ne:** reduce the leakage of blocking feedback | All five UI mappers in `feature:chat:impl` / `feature:contacts:impl`; two strings removed; ADR 0029 §3 amended | ✅ |
| R2 | **Nasıl — sender gets a generic "gönderilemedi":** the ordinary *"Not sent. Tap for options."* bubble note and the generic *"Something went wrong. Please try again."* toast; no sentence names the cause | `MessageErrorText`, `ChatScreen`, `ContactInfoMessages`, `ForwardMessages`, `ContactsErrorMessages` | ✅ |
| R3 | **Nasıl — `Blocked` in the log:** English, PII-free Kermit line at the single mapper choke point | `BlockedRefusal.kt` + three `core:data` mappers | ✅ |
| R4 | **Nasıl — update ADR 0029** | Header `Amended: 2026-10-25`, decision 3, alternatives, consequences | ✅ |
| R5 | **Neden — remove the "honest Blocked" hint** | §2, §7 `F-01`/`F-02` | ✅ |
| R6 | Evaluate from four specialist viewpoints, per the project rules and design | This document §5–§7 | ✅ |

---

## 4. The decision, surface by surface

| Surface | Before | After |
| --- | --- | --- |
| Sender bubble (`MessageBubble`, `BubbleParts`) | *"Not sent. Tap for options."* + error icon, `colors.error` | **unchanged** — this is the generic "couldn't be sent" the sender already sees |
| `MessageErrorText` (`ChatScreen`, forward, location picker, media viewer toasts) | `Blocked → chat_error_blocked` | `Blocked, Unknown → chat_error_unknown` |
| `ChatEffect.ShowConversationError` (`ChatScreen`) | `Blocked → chat_error_blocked` | `NotFriends, Blocked, Unknown → chat_error_unknown` |
| `ContactInfoMessages` (`FriendError` + `ConversationError`) | both → `chat_error_blocked` | both grouped with `Unknown → chat_error_unknown` |
| `ForwardMessages` (list error) | `Blocked → chat_error_blocked` | `NotFriends, Blocked, Unknown → chat_error_unknown` |
| `ContactsErrorMessages` (add friend / create chat) | `Blocked → contacts_error_blocked` | `Blocked, Unknown → contacts_error_unknown` |
| `GroupErrorMessages`, `ConversationsScreen` | already generic (`groups_error_*`, `conversations_error_unknown`) | unchanged — verified, no leak |
| Blocker's own UI: `BlockedPeerBar`, `chat_contact_toast_blocked`, block dialog | shown only to the blocker | **unchanged** — the owner of the decision is still told everything |
| Diagnostics | reason visible to the user, not in a structured log | `logBlockedRefusal(...)` → `Sending a message refused: Blocked (MC017); a generic failure is shown to the sender (ADR 0029 §3)` |

**Deliberately rejected:** a *new* string such as "Your message couldn't be sent. Please try again."
used only by `Blocked`. It sounds generic but is a **differential oracle**: a blocked account would
always produce that exact sentence where a healthy account produces none. Reusing the resource that
`Unknown` already uses makes the feedback byte-identical to an ordinary unexplained failure on every
surface, on every platform. No new strings were added — two were deleted.

---

## 5. Rule compliance

| Rule | Check | Notes |
| --- | --- | --- |
| `R-LANG-1..9` | ✅ | All code, KDoc, the Kermit line, test names, ADR 0029 and this review are English. The Turkish task card is quoted only as a requirement here. |
| `R-LANG-3` | ✅ | No hard-coded UI text; all copy comes from `composeResources/values/strings.xml`. Two obsolete keys removed; no new key. |
| `R-LANG-4`, §13, §17 | ✅ | The only new log is an English Kermit `i { … }` line, no `println`, no message content, no user id, no email, no token — just a reason token, an SQLSTATE and an ADR pointer. |
| `R-MOD-3`, `R-MOD-4` | ✅ | Feature modules still depend only on `core:model` for these types; Kermit stays in `core:data`; `core:model`/`core:domain` changes are KDoc only. |
| `R-DC-7`, §6.2 (SOLID) | ✅ | Error objects stay behaviour-free data objects; the wording remains a mapper extension function; the diagnostic is a separate single-purpose helper. |
| `R-FB-3`, `R-COMP-43` | ✅ | Failure effects are still `MetoToastKind.Error` (error icon, error haptic, longer duration), still routed through the topmost toast host; no new feedback channel. |
| `R-COMP-20`, `R-COMP-28`, `R-COMP-29` | ✅ | No visual state added or removed; failure is still announced by text + icon, not by color alone; no semantics/preview changes needed (§6.1). |
| `R-OFF-10`, outbox | ✅ | `OutgoingMessageStatus.Failed(error)` and `OutboxEntity.failure_json` are unchanged; `Blocked` is still a typed, non-fatal failure with retry/discard. No Room schema change, therefore no outbox migration. |
| §14 (regression tests) | ✅ | 7 new tests in 3 classes; the existing `ForwardViewModelTest.aRefusedForwardIsReportedAndReleasesTheRow` still asserts the typed `Blocked` effect reaches the UI boundary. |
| §16.5 (documentation) | ✅ | ADR 0029 amended in place with date and review link; this review added under `docs/reviews/`. |

---

## 6. Four-specialist evaluation

### 6.1 Senior UI Designer

- **No new visual state.** The failed-send state was already designed and previewed: `MessageBubble`
  draws the `chat_message_failed` note in `labelSmall` / `colors.error` with an
  `AnimatedVisibility` (`expandVertically + fadeIn`), `BubbleParts` swaps in `MetoIcons.Error`, and
  the toast is a `MetoToastPill` in `MetoToastKind.Error`. This change replaces one branch in a text
  mapper; nothing moves, nothing is hidden, no component, token, preview or dark/light variant is
  added (`R-COMP-20`, `R-COMP-34`).
- **Copy stays inside the design system's vocabulary.** The replacement is the app's existing
  generic failure sentence — the same one used by chat, contacts, groups and conversations. A
  bespoke "couldn't be sent" string would have introduced a fifth error voice for one state; reusing
  `chat_error_unknown` / `contacts_error_unknown` keeps one voice for all unexplained failures.
- **The signal is not only color.** "Not sent", the error icon and the retry item in the bubble's
  dropdown survive (`R-COMP-29`), so a color-blind or screen-reader user still gets the same
  information as before. Screen readers read the standard toast text; nothing about the bubble's
  semantics changed.

### 6.2 Senior UX Designer

- **Honest about the outcome, silent about the cause.** The user still learns the message did not go
  through, can retry from the bubble menu, and is never told something false — unlike messengers
  that silently accept and drop. What they lose is the *diagnosis*, which is precisely the private
  fact. The amendment keeps ADR 0029's "honest refusal" while dropping the honesty that leaked.
- **Removes a socially loaded dead end.** *"You can't message this user right now"* invites a
  conclusion about the relationship and offers no remedy; *"Something went wrong. Please try
  again."* matches a transient failure and the retry affordance the screen already owns
  (`R-COMP-43`: a failure toast carries no action; the retry lives where the user expects it,
  `R-FB-7`). The error haptic and longer Error-toast duration still make the failure perceptible
  (`R-FB-3`); no extra haptic was added (`R-FB-2`).
- **Accepted cost, documented.** The copy says "Please try again" although a block is not
  transient. It becomes true the moment the block is lifted, so it is never a lie — and we do not
  add "you may have been blocked" hedges, a support link or a retry counter, because each would
  reintroduce an oracle. The trade-off is recorded in ADR 0029 §3 and in `R-03` below.
- **The blocker's journey is untouched.** `BlockedPeerBar` (*"You blocked X. Unblock them to
  message."*), the confirmation dialog (*"They won't be told."*) and the success toast (*"Blocked.
  They won't be told."*) still tell the person who owns the decision everything. The amendment
  finally makes that promise true on the other side of the conversation.

### 6.3 Senior Compose Multiplatform Developer

- **The edit is below the composable boundary.** All changes are in pure `StringResource` choices
  and in `suspend` `getString` wrappers — no `@Composable` signature, `UiState`, effect channel or
  state holder changed. `ChatUiState`, `MessageStatusUi` and the effect classes keep their stable,
  `@Serializable` shapes, so recomposition and skipping behaviour are identical on Android, iOS and
  Desktop.
- **A pure, testable seam was added.** `MessageErrorText.textResource()` now returns a
  `StringResource`; `messageErrorText` only resolves it (with format args where needed). This
  splits the *wording decision* from resource resolution, so the privacy rule can be asserted in
  `commonTest` on every target without spinning up a resource reader — the same technique already
  used by `OfflineMessageActionsUiStateTest` for offline reason strings.
- **Generated accessors were handled.** Compose Resources generates the string keys as extension
  properties, so every `Res.string.*` use needs its import. The two deleted keys
  (`chat_error_blocked`, `contacts_error_blocked`) were grep-verified to have **zero** remaining
  code references; the four removed imports are gone; the new test files import their `Res` and
  each accessor they use. The only remaining mention is a *historical* line in
  `docs/reviews/2026-10-21-forward-message-review.md`, which is a record of a past state and is
  intentionally left untouched.
- **Exhaustive `when`s stay exhaustive.** Grouping `Blocked` with `Unknown` keeps every sealed
  `when` complete; a future error subtype still fails compilation until someone decides its
  wording — and the KDoc on the three model types now tells that author which wording is allowed.
  The toast pipeline (`ChatScreen`'s `else -> host.show(effect.message(), MetoToastKind.Error)`),
  sheet-hosted toasts (`LocalMetoToastState`, `R-COMP-43`) and the forward/location/media-viewer
  call sites of `messageErrorText` are unchanged.

### 6.4 Senior Kotlin Developer

- **Typed errors are preserved end-to-end.** `MessageError.Blocked`, `ConversationError.Blocked`
  and `FriendError.Blocked` remain `@Serializable data object`s: the outbox still persists
  `failure_json`, `isFatal` still distinguishes fatal from retryable failures, `ChatViewModel` still
  routes `ShowMessageError(Blocked)`, and `ForwardViewModelTest` still sees the typed effect. Only
  the final *presentation* mapping changed — no domain or data API churn, no schema migration.
- **One logging choke point, not a scattered side effect.** `logBlockedRefusal(BlockedAction)`
  lives in `core:data/common/BlockedRefusal.kt` and is called from the `USER_BLOCKED` branch of the
  three error mappers — the single place where a remote SQLSTATE becomes a domain error. No
  repository, use case or screen has to remember to log, and the UI never needs the reason. The
  `BlockedAction` enum keeps the log label typed instead of free-form; the message is a lazy Kermit
  lambda (`i { … }`), so it costs nothing when the severity filters it. The same pattern already
  exists in `postgrestFailure` (which logs schema drift inside a mapper), so the one intentional
  side effect is consistent with the codebase.
- **Pure overloads for testability.** `RemoteFailure.toMessageError()` /
  `toConversationError()` / `toFriendError()` were added following the pattern of
  `DataExportErrorMapper` and `ProfileErrorMapper`; `Throwable.toXError()` delegates to them. The
  mapping is now a pure `when` over a sealed type that tests can call directly, while every existing
  call site — including the `Throwable::toConversationError` / `Throwable::toFriendError` callable
  references in `toResult(...)` — keeps resolving to the `Throwable` overload by receiver type.
- **No new dependencies, no dangerous constructs.** No `!!`, `GlobalScope`, hard-coded dispatcher,
  `println`, new `@Suppress` without justification, or cross-feature dependency. The KDoc on the
  model errors now states "never render a block-specific string from this value", so the invariant
  is visible exactly where a future contributor would add a new UI branch.

---

## 7. Privacy & security findings (`engineering-privacy-engineer`, `security-architect`)

| ID | Sev | Area | Finding | Disposition |
| --- | --- | --- | --- | --- |
| **F-01** | **P1** | `feature:chat:impl` | The message-error toast named the block ("You can't message this user right now"), disclosing the blocker's private action to the blocked user. | **Fixed** — `Blocked` shares `chat_error_unknown` with `Unknown`; string deleted. |
| **F-02** | **P1** | chat / contacts | Contact info, the forward picker, chat-open failures, add-friend and create-chat each had their own block sentence — the leak was not confined to sending. | **Fixed** — all seven branches collapsed; groups/conversations verified already generic. |
| **F-03** | **P2** | Privacy design | Replacing one dedicated string with *another* dedicated (but generic-sounding) string leaves a differential oracle. | **Rejected** — reuse the existing `Unknown` resource on every surface; no new string. |
| **F-04** | **P2** | Diagnostics | Hiding the reason must not destroy the support trail. | **Fixed** — `Blocked (MC017)` Kermit line at the mapper choke point; typed error preserved. |
| **F-05** | **P2** | UX / privacy boundary | Over-correcting would hide the block from the blocker, who is entitled to know. | **Fixed** — `BlockedPeerBar`, block dialog and blocker-only toast unchanged. |
| **F-06** | **P3** | Testability | A copy-only change with no executable assertion can regress silently. | **Fixed** — pure mappers + 7 regression tests (§8). |
| **F-07** | **P1** | Verification | No JDK/Gradle in this sandbox: compilation, generated accessors and tests must run in CI. | **Open — gated by CI (§9).** |

### Residual risks (accepted, recorded in ADR 0029 Consequences)

- **R-01 — server-side signal.** A modified client can still read `MC017` and the `user_blocked`
  message from the raw PostgREST response (`20261025120000_user_relationships.sql:141`). Client
  wording cannot hide a server error code. Closing it needs a server decision — a generic
  SQLSTATE/message, or the accept-and-discard pipeline ADR 0029 already rejected — and a migration.
  **Recommendation (security-architect):** track as a follow-up ADR; do not couple it to this
  client-side privacy fix, which already protects every ordinary user.
- **R-02 — deterministic failure.** While the block stands, *every* message from the blocked sender
  fails, so a determined user can still infer something from the pattern. Eliminating this requires
  the accept-and-discard design (message pipeline, unread counts, push — ADR 0029's rejected
  alternative). The task is to **reduce** leakage, and the explicit hint is gone.
- **R-03 — futile retries.** The generic copy invites retries that cannot succeed until unblock.
  Accepted: "try again" becomes true when the block is lifted, and the alternative (explaining why)
  is the leak itself.

---

## 8. Regression tests added

| Test | Covers |
| --- | --- |
| `BlockedRefusalMapperTest.MC017 keeps the typed Blocked reason for messages conversations and friendships` | The reason still reaches the domain (and therefore the Kermit line) in all three mappers. |
| `BlockedRefusalMapperTest.other domain codes never become a block` | No unrelated SQLSTATE is misreported as a block. |
| `BlockedRefusalMapperTest.actionable infrastructure failures keep their own reason` | Network / session-expired stay actionable — the generic collapse is not a blanket catch-all. |
| `MessageErrorTextTest.a blocked send uses the same wording as an unknown failure` | Sender-facing copy is byte-identical to `Unknown`; no dedicated block resource. |
| `MessageErrorTextTest.actionable message errors keep their own wording` | Network, session and validation errors keep their specific copy. |
| `ContactsErrorMessagesTest.a block refusal reads exactly like an unknown failure` | Both contacts error families collapse to `contacts_error_unknown`. |
| `ContactsErrorMessagesTest.actionable failures keep their own wording` | Network, session and not-friends errors stay distinct. |

Existing test kept as an end-to-end guard: `ForwardViewModelTest.aRefusedForwardIsReportedAndReleasesTheRow`
still asserts `ForwardEffect.ShowMessageError(MessageError.Blocked)` — the typed reason travels to
the UI boundary; only its rendering changed.

The remaining four collapsed branches (`ChatScreen`, `ContactInfoMessages` ×2, `ForwardMessages`) are
grouped inside exhaustive `when` expressions over sealed interfaces, so a future branch that
reintroduces a distinct resource is a compile-visible one-line diff; they are covered by the same
pure-resource technique as `MessageErrorText` rather than by a resource reader in `commonTest`.

---

## 9. What CI must confirm first

No JDK, Gradle binary or Gradle 9.8.1 wrapper distribution is available in this sandbox (verified:
`java: command not found`, empty `~/.gradle`), so the following are static-review conclusions gated
on the first CI build:

1. **Generated Compose string accessors** — `feature:chat:impl` and `feature:contacts:impl` must
   regenerate `Res` cleanly after removing `chat_error_blocked` / `contacts_error_blocked`; confirm
   no stale `Res.string.*` reference compiles anywhere (grep in this review found none in code).
2. **Overload resolution** — `Throwable::toConversationError` / `Throwable::toFriendError` in
   `PagerEvent.toResult(...)` still bind to the `Throwable` overloads after adding the
   `RemoteFailure` overloads (`RemoteFailure` is not a `Throwable`, so the receiver disambiguates).
3. **Pure resource helper** — `getString(StringResource, vararg Any)` / `getString(StringResource)`
   resolve in `MessageErrorText.kt` on Android, iOS and JVM; `MediaFormatter.fileSize` args unchanged.
4. **Test suites** — `./gradlew :core:data:jvmTest :feature:chat:impl:jvmTest :feature:contacts:impl:jvmTest`
   and `./gradlew :shared:allTests`.
5. **Static analysis + builds** — `./gradlew spotlessCheck detekt`,
   `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS`,
   `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64` (macOS runner).

---

## 10. Files changed

| Layer | File | Change |
| --- | --- | --- |
| Docs | `docs/adr/0029-contact-info.md` | Amended header; decision 3 rewritten + amendment rationale; alternative and consequences updated; residual risk registered. |
| Docs | `docs/reviews/2026-10-25-blocked-refusal-privacy-review.md` | This review. |
| `core:model` | `MessageError.kt`, `ConversationError.kt`, `FriendError.kt` | KDoc: `Blocked` is diagnostics-only, never rendered as a block-specific string. |
| `core:domain` | `MessageRepository.kt` | `forwardMessage` KDoc notes the generic failure shown to the sender. |
| `core:data` | `common/BlockedRefusal.kt` (new) | Typed `BlockedAction` + Kermit `Blocked (MC017)` diagnostic. |
| `core:data` | `MessageErrorMapper.kt`, `ConversationErrorMapper.kt`, `FriendErrorMapper.kt` | `RemoteFailure` overloads (pure, testable); `MC017` branch logs the hidden reason. |
| `core:data` | `commonTest/.../BlockedRefusalMapperTest.kt` (new) | 3 tests. |
| `feature:chat:impl` | `MessageErrorText.kt` | New pure `textResource()`; `Blocked` grouped with `Unknown`. |
| `feature:chat:impl` | `ChatScreen.kt`, `contact/ContactInfoMessages.kt`, `forward/ForwardMessages.kt` | `Blocked` grouped with `Unknown`; obsolete imports removed. |
| `feature:chat:impl` | `composeResources/values/strings.xml` | `chat_error_blocked` removed. |
| `feature:chat:impl` | `commonTest/.../MessageErrorTextTest.kt` (new) | 2 tests. |
| `feature:contacts:impl` | `ui/message/ContactsErrorMessages.kt` | Both `Blocked` branches grouped with `Unknown`. |
| `feature:contacts:impl` | `composeResources/values/strings.xml` | `contacts_error_blocked` removed. |
| `feature:contacts:impl` | `commonTest/.../ContactsErrorMessagesTest.kt` (new) | 2 tests. |

No Supabase migration, Room schema change, `libs.versions.toml` entry or new UI string was needed.
