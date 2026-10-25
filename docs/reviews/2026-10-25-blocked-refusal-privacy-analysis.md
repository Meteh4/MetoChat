<!--suppress SpellCheckingInspection -->
# Analyst review — is the blocked-refusal privacy fix flawless?

- **Reviewed:** branch `arena/f60a8c8b-metochat`, base `cac8f3b`, first implementation `21779d5`
- **Date:** 2026-10-25
- **Task:** "Engelleme geri bildiriminin sızıntısını azaltma" — reduce the leakage of blocking feedback
- **Inputs:** [ADR 0029 §3](../adr/0029-contact-info.md), the
  [senior review](2026-10-25-blocked-refusal-privacy-review.md), `PROJECT_RULES.md` §§0/13/14/16/17/18,
  all changed sources, the `20261025120000_user_relationships.sql` triggers, and the existing test
  suites in six modules.
- **Method:** a second, adversarial pass from a professional-analyst standpoint — requirement
  traceability, static call-site tracing, compile-risk modelling, threat modelling of the refusal
  channel, Definition-of-Done audit, and independent verification of the first review's own claims.
  **No JVM, compiler or Gradle distribution exists in this sandbox**, so every compile-dependent
  conclusion is marked and listed in §5.2.

---

## 0. Executive verdict

The first pass fixed the **user-visible** disclosure correctly: the sender now reads the exact same
words as for an unexplained failure, the reason is preserved for diagnostics, and no new string was
introduced. But "correct" is not "flawless". A task that claims to close a privacy channel must also
hold up under (a) a compiler it has never seen, (b) a contributor who adds one more branch, (c) an
attacker who reads the raw HTTP response, and (d) the project's own Definition of Done.

I found **15 further items**:

| Disposition | Count | IDs |
| --- | --- | --- |
| **Fixed in this round** | 8 | `G-02` … `G-09` |
| **Open — needs a decision or an environment** | 3 | `G-01`, `G-10`, `G-11` |
| **Accepted residual risk / out of scope** | 4 | `G-12` … `G-15` |

**The only item that can stop the task from being genuinely flawless is `G-01`:** the database still
answers a blocked sender with `MC017 / user_blocked`. No amount of client-side copy can hide a server
error code from a modified client. This is a **product decision**, not a client bug — this task is
explicitly a *client-side reduction* of leakage and its ADR already records the channel. §5.1 ranks
the three real options so the follow-up ADR can start from evidence instead of guesswork.

Everything else that could be closed without a server migration, a new dependency or a compiler has
been closed. The regression suite grew from **7 tests in 3 classes** to **17 tests in 6 classes**,
and now covers **every** user-facing error surface, not just two of them.

---

## 1. Requirement traceability (re-verified, not assumed)

| Original requirement | Evidence after round 2 | Status |
| --- | --- | --- |
| Sender receives a generic "couldn't be sent" message | Bubble keeps *"Not sent. Tap for options."*; every `Blocked` branch resolves to `chat_error_unknown` / `contacts_error_unknown`, the same resource as `Unknown`. Asserted by `PrivacyErrorCopyTest`, `ContactsErrorMessagesTest`, `GroupErrorMessagesTest`, `ConversationsErrorMessagesTest`. | ✅ |
| Logs retain `Blocked` | `BlockedAction.diagnosticMessage()` produces `… refused: Blocked (MC017); a generic failure is shown to the sender (ADR 0029 §3)` at each `Throwable.to…Error()` boundary; the wording itself is unit tested. | ✅ (`G-11` caveat) |
| ADR 0029 updated | Header, decision 3, alternatives, consequences and residual-risk register amended; links to both the review and this analysis. | ✅ |
| Internal `Blocked` types preserved | `MessageError.Blocked`, `ConversationError.Blocked`, `FriendError.Blocked`, `RemoteErrorCodes.USER_BLOCKED`, outbox `failure_json`, `isFatal`, retry/discard all unchanged. | ✅ |
| No new UI string; English-only | Two keys deleted, none added; all new code/KDoc/test names/docs in English. | ✅ |
| Application rules and design respected | §7 below audits `PROJECT_RULES.md` §18 item by item. No composable, component, navigation route, Room schema or migration touched. | ✅ (CI pending) |
| Four specialist angles evaluated | Senior UI / UX / Compose Multiplatform / Kotlin — §6 of the [senior review](2026-10-25-blocked-refusal-privacy-review.md); this analysis adds the `engineering-privacy-engineer` / `security-architect` depth to §5.1. | ✅ |

---

## 2. Gap register

Severity is the impact on the privacy guarantee, not on the build.

| ID | Sev | Category | Gap found in the first pass | Disposition |
| --- | --- | --- | --- | --- |
| `G-01` | **P1** | Protocol / security | The server still returns `MC017` + `user_blocked`; a modified client or a proxy reads the block directly. Client copy protects only honest clients. | **Open — decision required** (§5.1) |
| `G-02` | **P1** | Diagnostics | The `Blocked (MC017)` Kermit line was the *only* trace of the hidden reason, but nothing asserted its wording, its English-only/PII-free property, or even that it is emitted. A refactor could silently delete the diagnostic while the UI stayed generic. | **Fixed** — pure `diagnosticMessage()` + 2 dedicated tests (`G-02` detail, §4.1) |
| `G-03` | **P1** | Compile risk | `Throwable::toConversationError` / `Throwable::toFriendError` callable references in `PagerEvent.toResult(...)` were kept after adding `RemoteFailure` overloads. The repo has **no precedent** for a callable reference to an overloaded extension mapper; with no compiler available, "the receiver disambiguates" was an unverified assumption. | **Fixed** — all 3 replaced with explicitly typed lambdas (§4.2) |
| `G-04` | **P1** | Kotlin correctness | `messageErrorText` ended with `else -> getString(error.textResource())`. A future `MessageError` subtype carrying format arguments would silently render with **zero arguments** (or crash on Android). | **Fixed** — exhaustive `when`, 16/16 subtypes verified (§4.3) |
| `G-05` | **P2** | Architecture / honesty | The review called `RemoteFailure.toXError()` "pure", but each `MC017` branch called `logBlockedRefusal()` inside it. Tests therefore emitted logs; the "pure mapper for testability" claim was false, and a pure mapper is the wrong place for a side effect anyway. | **Fixed** — log moved to the `Throwable.to…Error()` boundaries via `.also`; `RemoteFailure` overloads are now genuinely side-effect-free (§4.4) |
| `G-06` | **P2** | Regression safety | The "no block oracle" rule was copy-pasted into 7 branches across 5 mappers, but only 2 surfaces had tests. An exhaustive `when` is a compile hint, not a privacy assertion: adding a new *generic-sounding* `Blocked` string still compiles. The already-generic groups/conversations mappers had no guard at all. | **Fixed** — pure shared `StringResource` mappers for all chat surfaces; groups/conversations mappers made testable; 10 new tests (8 in 3 new classes, 2 added to the mapper test) (§4.5) |
| `G-07` | **P2** | Process | The invariant existed only in an ADR and three KDocs. `PROJECT_RULES.md` §17 had no rule against disclosing a private relationship decision, §18 had no privacy checkbox, and no PR checklist artifact existed for this change. | **Fixed** — §17 bullet + §18 **Privacy** checkbox; ready-to-paste DoD checklist in §7 (§4.6) |
| `G-08` | **P2** | Documentation accuracy | Three inaccuracies: (a) KDoc said `Blocked` was "diagnostics only" although it drives outbox `failure_json`, `isFatal` and retry; (b) `RemoteErrorCodes` "source of truth" KDoc omitted the migration that defines `MC017`; (c) the historical `2026-10-21-forward-message-review.md` still describes `chat_error_blocked` as live copy. | **Fixed** (§4.7) |
| `G-09` | **P2** | Hygiene in touched files | Two pre-existing unused imports (`chat_forward_success` in `ChatScreen.kt`, `androidx.compose.ui.unit.dp` in `ConversationsScreen.kt`) sat in files this change edits, risking a `detekt` failure attributed to the new PR. | **Fixed** — both removed (§4.8) |
| `G-10` | **P2** | Verification | No JDK, Gradle binary or wrapper distribution in the sandbox; **nothing has been compiled or executed**. Generated `Res` accessors, `enum entries` on all KMP targets, `internal` visibility, and `getString(StringResource, vararg Any)` remain unverified. | **Open — CI gate** (§5.2) |
| `G-11` | **P3** | Observability | No Kermit configuration exists anywhere in the repo (`Logger.setLogWriters` / severity are never set). If a future release hardening raises the minimum severity above `Info`, the only `Blocked` diagnostic disappears silently; nothing asserts emission. | **Open — recommendation** (§5.3) |
| `G-12` | **P3** | Log volume | One `MC017` failure can be mapped 2–3 times (`isFatal`, `withNetworkRetry`, delivery catch), emitting the same line repeatedly. | **Accepted** (§6.1) |
| `G-13` | **P3** | Privacy (inherent) | A blocked sender's messages fail **deterministically**, which is itself an inference channel; the generic copy also invites retries that cannot succeed until unblock. | **Accepted** — requires option C (§6.2) |
| `G-14` | **P3** | Process debt | §18 requires "ADR / README / CHANGELOG updated if needed", but no `CHANGELOG.md` exists in the repository. This is a checklist defect, not a defect of this task. | **Accepted** (§6.3) |
| `G-15` | **P3** | ADR hygiene | A purist would record the reversal as a new ADR rather than amend 0029 in place. | **Accepted** — repo precedent (ADR 0013, 0026) supports dated in-place amendments (§6.4) |

---

## 3. What "flawless" means here — the acceptance bar I used

1. **Indistinguishable copy.** `Blocked` must resolve to the *same resource object* as `Unknown` on
   every surface and platform — not merely similar wording.
2. **No differential oracle.** No dedicated string, no distinct toast kind, no distinct haptic, no
   distinct timing, no analytics event keyed on the reason.
3. **Recoverable diagnostics.** The reason must still be discoverable by support, in English, without
   personal data, and its wording must be testable.
4. **No behavioural regression.** Outbox state, retry/discard, blocker-only UI, actionable errors
   (network/session/validation) all keep their previous behaviour.
5. **Regression-proof.** A future contributor must break a **test**, not just a convention, to
   reintroduce the leak.
6. **Process-covered.** The rule must be in the standards and the PR checklist, not only in an ADR.
7. **Honestly bounded.** Residual channels must be named with their owner and a decision date, not
   hidden behind "fixed".

---

## 4. Fixed gaps — what changed

### 4.1 `G-02` — the diagnostic is now testable

`core:data/common/BlockedRefusal.kt` gained `internal fun BlockedAction.diagnosticMessage(): String`
— a pure function that builds the English, single-line, PII-free log message. `logBlockedRefusal()`
is now just `log.i { action.diagnosticMessage() }`, preserving the lazy Kermit lambda.

`BlockedRefusalMapperTest` grew from 3 to 5 tests and asserts that each `BlockedAction` line contains
`Blocked`, `MC017`, the operation label, no `@`, no newline, and that all three labels are distinct.
The typed `MC017 → Blocked` mapping and the "unrelated codes are not blocks" invariants remain.

**Residual honesty:** the tests assert the *line*, not that Kermit actually emitted it — capturing the
global `Logger` needs `kermit-test` (a new `libs.versions.toml` dependency) and a compiler. See
`G-11`.

### 4.2 `G-03` — the compile guess is gone

Rather than trust an unverified resolution rule, the three callable references in
`OfflineFirstConversationRepository.kt` and `OfflineFirstFriendRepository.kt` became explicitly typed
lambdas:

```kotlin
event.toResult({ error: Throwable -> error.toConversationError() }, ConversationEntity::toDomain)
```

`error` is statically `Throwable`, so overload resolution is trivially unambiguous; semantics are
unchanged; `PagerEvent.toResult` is `inline`, so there is no allocation concern.

### 4.3 `G-04` — exhaustive `when` instead of `else`

Both `MessageError.textResource()` and `messageErrorText()` now enumerate all 16 `MessageError`
subtypes (a script compared the branch set against the sealed interface in `core:model`: 16/16 in
each). A new subtype carrying format arguments forces a compiler error in two places instead of
silently producing a resource with unfilled placeholders.

### 4.4 `G-05` — pure mappers are actually pure

```
Throwable.toXError()  ──(toRemoteFailure)──▶  RemoteFailure.toXError()   [pure when, tested]
        │
        └── .also { if (it == Blocked) logBlockedRefusal(action) }         [one log per boundary]
```

The `RemoteFailure` overloads now contain no logging and no imports beyond the mapping itself. Tests
call them without side effects. The single choke point is the `Throwable` boundary — which is also
the point every real failure genuinely passes through.

### 4.5 `G-06` — one policy, one test per surface

New pure `StringResource` mappers, all `internal` and all asserted:

| Mapper | Used by | Test |
| --- | --- | --- |
| `MessageError.textResource()` | chat screen, forward picker, location picker, media toasts | `MessageErrorTextTest`, `PrivacyErrorCopyTest` |
| `ConversationError.chatErrorResource()` (new `ConversationErrorText.kt`) | `ChatScreen`, `ForwardMessages` (duplicated `when` deleted) | `PrivacyErrorCopyTest` |
| `FriendError.friendErrorResource()` / `ConversationError.conversationErrorResource()` | `ContactInfoMessages` | `PrivacyErrorCopyTest` |
| `FriendError.message()` / `ConversationError.message()` | `ContactsErrorMessages` | `ContactsErrorMessagesTest` |
| `FriendError.groupsMessage()` / `ConversationError.muteMessage()` | `GroupErrorMessages` | `GroupErrorMessagesTest` (new) |
| `ConversationError.message()` / `.pinMessage()` / `.archiveMessage()` (`private` → `internal`) | `ConversationsScreen` | `ConversationsErrorMessagesTest` (new) |

`PrivacyErrorCopyTest` is the canonical "no oracle" guard: it asserts **resource identity**
(`Blocked.`resource == `Unknown.`resource) for all four chat error families, plus that actionable
network errors stay distinct. That last assertion matters — a lazy "fix" that collapses *everything*
to one string would pass the privacy test but destroy the UX; the suite catches it.

### 4.6 `G-07` — the rule is now enforceable

`PROJECT_RULES.md` §17 gained a Security bullet defining the invariant (including the
"differential oracle" reasoning), and §18 gained a **Privacy** group with a checkbox that must be
ticked in every PR description. The concrete checklist for this PR is in §7.

### 4.7 `G-08` — documentation tells the truth

- The three `core:model` KDocs now say the **reason** is private (not that the type is
  "diagnostics only"); they still mention outbox/retry responsibilities.
- `RemoteErrorCodes` KDoc now cites `20261025120000_user_relationships.sql` as the source of `MC017`.
- `docs/reviews/2026-10-21-forward-message-review.md` opens with a dated, English superseded note
  pointing at the amended ADR, the review and this analysis. (The historical document itself is in
  Turkish, which predates R-LANG-6; rewriting a historical review is out of scope — `G-14`.)
- The [senior review](2026-10-25-blocked-refusal-privacy-review.md) was corrected: §6.4, §8, §9 and
  §10 now describe the hardened state, and its "7 tests / pure overloads / callable references"
  claims are updated.

### 4.8 `G-09` — no hygiene debt left in touched files

Removed `chat_forward_success` (`ChatScreen.kt`) and `androidx.compose.ui.unit.dp`
(`ConversationsScreen.kt`). An import-usage scan over all 17 touched Kotlin files reports no other
unused imports (the `getValue` / `setValue` imports are used implicitly by property delegation).

---

## 5. Open items — decisions and environment

### 5.1 `G-01` (P1, decision required) — the server still says "blocked"

**Evidence.** `supabase/migrations/20261025120000_user_relationships.sql:141, 163, 193`:

```sql
if other is not null and public.users_block_each_other(new.sender_id, other) then
    raise exception 'user_blocked' using errcode = 'MC017';
end if;
```

`MC017` is fired when **either** side has blocked the other. PostgREST returns the SQLSTATE and the
message in the HTTP body. The official client now discards that reason from the UI, but the response
is still readable by a modified client, a proxy, or a debug console. **Client wording can never fix
a server error code.** The first review logged this as `R-01`; it is the single largest remaining
leak, and it is a decision, not an oversight.

| Option | What it does | Privacy gain | Cost / risk | Verdict |
| --- | --- | --- | --- | --- |
| **A — status quo (current)** | Keep `MC017 / user_blocked`, hide it in the UI and log `Blocked` client-side. | Protects every ordinary user; no modified-client protection. | Zero. | **Keep for this task.** Record the decision in the PR description. |
| **B — generic refusal code, reason in server logs** | Replace the three raises with a generic SQLSTATE (e.g. unused `MC032` / `action_refused`) and `raise log 'refusal_reason=Blocked …'` before it. Client maps the generic code to `Unknown`; `Blocked` becomes a server-log concept. | Closes the protocol channel for **all** clients. | Needs a new migration, `RemoteErrorCodes` change, mapper changes, a *second* ADR amendment, and — critically — a **support process**: the reason moves out of the client log, so support must query Supabase logs. The original requirement "log'da `Blocked`" would then be satisfied **server-side**, which is a scope and semantics change. | **Recommend as the follow-up ADR**, with a support-tooling decision attached. |
| **C — accept-and-discard** | Accept the message, never deliver it; sender sees a normal send. | Strongest: no failure, no deterministic inference. | Touches the message pipeline, unread counts, receipts and push; introduces a "silent lie" UX. ADR 0029 already rejected this with reasons. | Do not reopen without an explicit product decision. |
| **D — intentional noise** | Also fail a fraction of healthy sends so a block is not deterministic. | Weak statistical obfuscation. | Deliberately degrades reliability and is still statistically distinguishable. | **Reject.** |

**Sketch for option B** (one of three triggers; the other two are identical in shape):

```sql
-- new migration, e.g. 20261105_generic_relationship_refusal.sql
create or replace function public.refuse_blocked_direct_message()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    -- … existing `other` lookup …
    if other is not null and public.users_block_each_other(new.sender_id, other) then
        -- Reason token only: no user ids, no conversation ids, no message content.
        raise log 'refusal_reason=Blocked action=direct_message adr=0029';
        raise exception 'action_refused' using errcode = 'MC032';
    end if;
    return new;
end;
$$;
```

Client side: `RemoteErrorCodes.ACTION_REFUSED = "MC032"`; the three mappers map it to `Unknown`;
`USER_BLOCKED` is removed from client mappers (or kept as a deprecated server-only constant). The
ADR must then state where diagnostics live and how support correlates a user report without PII in
the log line.

**Why this is not in the current patch:** it changes the server contract, requires a migration and
an RLS/trigger review, needs `supabase db push` (unavailable here), and contradicts the task's
explicit "log'da `Blocked`" on the **client** — a product decision with support implications.

### 5.2 `G-10` (P2) — nothing has been compiled

Verified absent: `java`, `gradle`, `~/.gradle`. Static verification performed here: brace/paren/bracket
balance on all 17 touched Kotlin files; 16/16 subtype exhaustiveness for both message-error `when`
expressions; import-usage and stale `Res.string.*` scans; XML validity of both `strings.xml`; all
Markdown links resolvable; no remaining `chat_error_blocked` / `contacts_error_blocked` references.

CI must confirm (full list in §9 of the [senior review](2026-10-25-blocked-refusal-privacy-review.md)):

1. `Res` regeneration after deleting two string keys; no stale accessor compiles.
2. Generated `Res.string.*` properties visible to the `commonTest` compilations of four modules.
3. The three newly `internal` `ConversationsScreen` mappers have no same-package clash.
4. `BlockedAction.entries` available on Kotlin 2.4 across JVM / Android / iOS / Desktop.
5. `getString(StringResource, vararg Any)` and `MediaFormatter.fileSize` resolve on all targets.
6. `./gradlew :core:data:jvmTest :feature:chat:impl:jvmTest :feature:contacts:impl:jvmTest :feature:groups:impl:jvmTest :feature:conversations:impl:jvmTest`
7. `./gradlew :shared:allTests`, `./gradlew spotlessCheck detekt`,
   `./gradlew :androidApp:assembleDebug :desktopApp:packageDistributionForCurrentOS`,
   `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64` (macOS runner).

**Acceptance rule:** the PR is not "done" until 1–7 are green. If 2 fails, the fallback is to assert
resource *values* through `getString` in an instrumented target instead of `StringResource`
identity in `commonTest`.

### 5.3 `G-11` (P3) — pin the diagnostic's severity contract

`grep` finds no Kermit configuration anywhere in the repository, so `log.i { … }` relies on the
library default. A future release hardening (`minSeverity = Warn`) would silently remove the only
`Blocked` trace while all UI tests stayed green — a privacy-safe but diagnostically blind state.

**Recommendation (next task, needs a version-catalog change and a compiler):**
- Add `kermit-test` to `libs.versions.toml` and a test that installs a capturing `LogWriter`, maps a
  synthetic `MC017` throwable through `Throwable.toMessageError()`, and asserts one line containing
  `Blocked (MC017)` and no PII.
- Declare the severity contract explicitly in `BlockedRefusal.kt` KDoc and in `:shared`'s Kermit
  setup: either `Info` is guaranteed in release, or the line moves to `Warn`.
- Until then, §4.1's pure-message tests are the best available guarantee.

---

## 6. Accepted residual risks (with owners)

### 6.1 `G-12` — duplicate diagnostic lines

`OfflineFirstMessageRepository` maps the same throwable in `isFatal`, `withNetworkRetry` and the
delivery catch, so a single refusal can emit 2–3 identical lines. Accepted: the line is cheap,
idempotent, PII-free and trivially deduplicated by log tooling on `(label, MC017)`. Deduplicating in
code would require per-failure correlation state in the outbox — complexity for no privacy gain.

### 6.2 `G-13` — deterministic failure and futile retries

While a block stands, *every* attempt fails; a determined sender can infer the state from the
pattern, and "Please try again" invites retries that cannot succeed. Only option C (accept-and-
discard) removes this, at the cost ADR 0029 already rejected. The task asks to **reduce** leakage;
the explicit hint is gone. Owner: the follow-up ADR for `G-01`.

### 6.3 `G-14` — the checklist references a file that does not exist

`PROJECT_RULES.md` §18 says "ADR / README / CHANGELOG updated if needed", but there is no
`CHANGELOG.md` in the repository. For this PR the item is **N/A**: ADR 0029 was updated, README was
not affected, and there is no changelog to update. Flagging rather than creating a changelog, because
inventing a release-log convention is a separate repository-wide decision. Owner: maintainers.

### 6.4 `G-15` — amend vs new ADR

Amending ADR 0029 in place with a dated "Amended:" header follows existing precedent (ADR 0013,
0026). A new ADR would split the blocking story across two documents. Accepted. Owner: maintainers.

---

## 7. Definition of Done — ready-to-paste PR checklist

Reproduces `PROJECT_RULES.md` §18 with an honest status per item. "N/A" means the change does not
touch that concern, not that it was skipped.

**Language**
- [x] All code, comments, strings, logs, tests and docs are in English. The Turkish task text is
      quoted only as a requirement in the docs. (Note: one *pre-existing* review doc is Turkish; a
      dated English superseded note was added — `G-08`.)

**Architecture**
- [x] Module dependency rules respected; no feature `impl` → feature `impl` dependency (the new
      shared mapper lives inside `feature:chat:impl`).
- [x] Supabase only in `core:network`/`core:data`; Room only in `core:database`/`core:data`.
      Kermit stays in `core:data`.
- [x] N/A — no new lists, no pagination, no outbox schema change (so no outbox migration).
- [x] N/A — no new dependencies. (`kermit-test` is a *recommendation* in `G-11`, deliberately not added without CI.)

**Data classes**
- [x] N/A — no new `data class`/`data object`.

**Navigation**
- [x] N/A — no new routes.

**UI & performance**
- [x] N/A — no composable, state, animation, permission, haptic or component change. Copy only,
      via Compose Resources. No `@Preview` changes needed because no visual state changed.

**Privacy** *(new §18 group, added by this task)*
- [x] No user-facing string or effect reveals a private relationship decision: all `Blocked`
      branches reuse the `Unknown` resource; the reason appears only in an English, PII-free Kermit
      line. Asserted by 17 tests.
- [ ] **Residual decision to record in the PR description:** the server still emits
      `MC017 / user_blocked` (`G-01`); a follow-up ADR will decide between option B (generic
      SQLSTATE + server-side reason log) and option C (accept-and-discard).

**Quality**
- [ ] Unit tests added (17 in 6 classes) — **`allTests` must run in CI** (`G-10`).
- [ ] `spotlessCheck` and `detekt` clean — **CI** (`G-10`).
- [ ] Builds on Android, iOS and Desktop — **CI** (`G-10`).
- [x] ADR 0029 updated; two reviews added; README unchanged; `CHANGELOG.md` does not exist (`G-14`).
- [x] N/A — no Supabase schema change, therefore no migration and no new RLS policy. (Option B
      in `G-01` *would* require both.)

---

## 8. Ordered next actions

1. **Run CI (gates 1–7 of §5.2).** This is the only thing standing between the code and a merge.
2. **Open the PR** from `arena/f60a8c8b-metochat` and paste §7 as the description; tick the
   **Privacy** checkbox and explicitly state the `G-01` decision.
3. **Create a follow-up ADR ticket for `G-01`** with option B as the recommended starting point,
   including the support-log correlation question and a migration + RLS review.
4. **Schedule `G-11`** (Kermit severity contract + capturing-log test) in the same diagnostics
   workstream; it needs `kermit-test` in `libs.versions.toml` and a real build.
5. **Maintainers:** decide whether to create `CHANGELOG.md` or amend §18 (`G-14`), and whether the
   historical Turkish reviews should be translated or explicitly grandfathered.

---

## 9. Round-2 change inventory

| Layer | Files | Why |
| --- | --- | --- |
| Standards | `PROJECT_RULES.md` | §17 invariant + §18 Privacy checkbox (`G-07`). |
| Docs | `docs/adr/0029-contact-info.md`, `docs/reviews/2026-10-25-blocked-refusal-privacy-review.md`, `docs/reviews/2026-10-21-forward-message-review.md`, this file | Accuracy, links, superseded note, gap register (`G-08`). |
| `core:data` | `common/BlockedRefusal.kt`, `common/RemoteErrorCodes.kt`, the three `…ErrorMapper.kt`, `OfflineFirstConversationRepository.kt`, `OfflineFirstFriendRepository.kt` | Pure diagnostic (`G-02`), pure mappers (`G-05`), unambiguous call sites (`G-03`), source-of-truth KDoc (`G-08`). |
| `core:model` | `MessageError.kt`, `ConversationError.kt`, `FriendError.kt` | Accurate KDoc (`G-08`). |
| `feature:chat:impl` | `ui/MessageErrorText.kt`, `ui/ConversationErrorText.kt` (new), `ui/ChatScreen.kt`, `ui/contact/ContactInfoMessages.kt`, `ui/forward/ForwardMessages.kt` | Exhaustive `when` (`G-04`), shared pure mappers and single-sourced policy (`G-06`), unused import (`G-09`). |
| `feature:conversations:impl` | `ui/ConversationsScreen.kt` | `internal` mappers for tests + unused import (`G-06`, `G-09`). |
| Tests | `core:data/…/BlockedRefusalMapperTest.kt` (5), `chat/…/MessageErrorTextTest.kt` (2), `chat/…/PrivacyErrorCopyTest.kt` (4, new), `contacts/…/ContactsErrorMessagesTest.kt` (2), `groups/…/GroupErrorMessagesTest.kt` (2, new), `conversations/…/ConversationsErrorMessagesTest.kt` (2, new) | `G-02`, `G-06`. |

No Supabase migration, Room schema change, new UI string, new dependency or new composable was
introduced in either round.
