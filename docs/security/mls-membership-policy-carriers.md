# Where the membership policy actually lives, and what the group state authenticates

**Box:** P04-004 — **open; this page does not close it.** **Written:** 2026-11-17. **Owned by:**
`tools/verify-mls-membership-policy-carriers.py`, which re-derives every count here from
`native/mls-core/src/*.rs` and `supabase/migrations/` and **refuses the box's checkbox** while the first measured
number below is still zero. Enforcement of the policy that *does* exist is owned by
`tools/verify-admin-sql-authority.py` (P04-012) and ADR 0068; the committed leaf-set checkpoint and its Kotlin
consumer are P03-035's; the equality of the 150 ceiling across layers is
`tools/verify-leaf-ceiling-and-size-bounds.py`'s (P04-030); the create-path config, the staging rule and the
`identity.binding` chain are `tools/verify-mls-group-creation-config.py`'s (P04-003); and the Kotlin side of the
same AAD projection is `tools/verify-mls-group-identity-mapping.py`'s (P04-002). Those are cited, not re-proved.

MEASURED: MLS group context extensions carried by this tree = 0; fields in the transport AAD projection = 6; policy or roster columns in the migration tree = 0; roster-shaped columns on the three MLS lifecycle tables = 1; leaves the committed projection may carry = 150; group leaves the product policy permits = 150; functions that compare a commit sender to an active registered device = 2

## 1. The box asks for a carrier; the tree has three different ones

P04-004 asks for "the application-level membership policy carried in group context extensions (conversation ID,
admin policy version, roster digest)", with the acceptance that *"policy data is authenticated by the MLS group state
and cannot be rewritten by the server."* Measured against the tree, each of the three named payloads exists **somewhere
else**, and none of them rides in a group context extension:

| the box names | what the tree carries | where it is authenticated | server-rewritable? |
| --- | --- | --- | --- |
| conversation ID | one of **6** AAD fields: account, conversation, GroupId, sender device, client message id, epoch | the application message's AEAD, per message (`group.set_aad(...)`, `send.rs:1241`) | no — a rewritten tuple fails the receiver's own recomputation |
| admin policy version | **nothing** — 0 `policy`/`roster` columns exist in the migration tree; authority is `conversation_participants.role`, checked inside the membership-track functions | SQL, at the moment of the membership RPC; no version number exists to compare | yes, in the sense that it is *never inside the ciphertext*: the DS's rows can change and no MLS message notices |
| roster digest | `encode_committed_leaf_set` — version 1, the epoch, the leaf count, then sorted `(account, device, key_version, fingerprint)` frames, computed from `group.members()` | MLS group state (it is read out of the OpenMLS tree), capped at **150** leaves | not stored by the DS at all — see §4 |

So the honest sentence is not "implemented" nor "missing": **the policy is split**, and the part the box calls
"authenticated by the group state" is authenticated per *message* rather than per *group*.

## 2. Per-message AAD is not group-state authentication, and OpenMLS says so

`MlsGroup::set_aad` in the pinned 0.9.2 is documented as *"Sets the additional authenticated data (AAD) for the next
outgoing message. This is ephemeral and will be reset by every API call that successfully returns an
`MlsMessageOut`."* It is not part of `GroupContext`, not in the tree hash, and not in the confirmed transcript — so a
member that changes its AAD changes nothing the other members can detect about the *group*; what changes is whether
the next ciphertext opens. That is a real and useful property (the receiver recomputes the projection from its own
authenticated row and refuses a mismatch — see the `aad()` comparisons in `release_application_plaintext`), but the
box's acceptance is about the group state, and per-message AAD is not it.

The AAD projection itself is the six fields above, each bounded (`MAX_IDENTIFIER_BYTES = 128`,
`MAX_GROUP_ID_BYTES = 255`, `EPOCH_BYTES = 8` exactly), refused if empty, prefixed by `AAD_DOMAIN`
(`"MetoChat MLS transport AAD\0"`) and the `[2, 0, 1]` version/suite prefix. `account_id` is *in* the projection and
deliberately *not* in the envelope's serialized fields — the envelope's comment says the receiver must supply that
identity "from its authenticated message row", because the row's sender is the authenticated thing.

### 2.1. The check that is wired inside, and the caller that is not (owner build, 2026-11-17)

The build above warned about this page's own subject, and the warnings are easy to misread as "the AAD is never
checked". They do not mean that. `release_application_plaintext` calls the equality check on its first line —
`require_expected_aad(processed.aad(), expected)?;` (`transport_aad.rs:86`) — so the inside of the guard is wired and
tested (`aad_mismatch_refuses_release`, `transport_aad.rs:251`). What has no production caller is the **entry point**:
the other place that name appears, `send.rs:1910`, sits inside `#[cfg(test)] mod tests` (opened at `send.rs:1443`).
Counted in production code with the definitions excluded: **0** release call sites, 1 internal call to the check; the
gate prints both and refuses this admission the moment the first stops being 0.

So nothing on the shipped native path refuses a message on AAD grounds. What refuses a route change today is the
Kotlin envelope, at parse time: `MlsTransportEnvelope.kt:170-171` throws
`MlsTransportEnvelopeFailure.WrongConversation` when the decoded conversation id is not the one the caller expected,
and `:183-184` throws `WrongEpoch` when the decoded epoch is not the expected one. Two consequences, pulling against
each other.

* Weaker than §2 can sound read alone: the native comparison §2 describes is a tested library function that the
  shipped path does not call. "The AAD seals the message" without this sentence is the same overreach in a nicer
  outfit, and §2's own load-bearing line is why the page does not get to say the guard protects group state either.
* Harder to fix than "then just call it": those two arms compare a **conversation id** and an **epoch**, not a
  membership policy. A peer on the same route in the same epoch whose policy expectation differs is exactly what
  `WrongConversation`/`WrongEpoch` cannot see, so wiring the release path would not add a carrier. The hole §1-§4
  describe stays open either way, which is why this box stays shut.

## 3. What carries "admin" is SQL, and it is unversioned by design

There is no policy version to authenticate: measured, **0** columns anywhere in the migration tree match
`policy|roster`, and the only `role` column lives on `conversation_participants`. The MLS lifecycle track never reads
it — `accept_mls_group_commit` authorizes on membership plus an `active` device, and the **2** functions that compare
a sender against a device (`accept_mls_group_commit`, `acknowledge_mls_group_commit`) raise `EE025`
`device_not_active` rather than consulting a role. ADR 0068 records that division and P04-012's gate pins it, so this
page adds only the observation that matters for the box: **a "policy version" field does not exist in either layer**,
which means an implementation of P04-004 is not filling a gap in a schema — it is inventing the field, and then
deciding what a stale version means for a group whose members are offline.

## 4. The roster projection: strongest and weakest part of the picture

`encode_committed_leaf_set` reads the roster out of the MLS tree, not out of a server answer: every member's Basic
credential is parsed, the set is sorted by `(account, device)`, an empty set, a duplicate `(account, device)` pair, an
over-long fingerprint, or a non-Basic credential is a refusal. That makes it the one item in the table above that is
genuinely *authenticated by group state* — a DS cannot rewrite it without producing a different tree hash, and it is
recomputed on every commit.

Two measured limits sit on it, and both belong in the box's decision:

* **It is capped at 150 leaves** (`const MAX_LEAVES: usize = crate::operational_policy::MlsOperationalConfig::max_group_leaves()`),
  which now equals the product policy's **150** (`const MAX_GROUP_LEAVES: usize = 150`, pinned across four layers by
  P04-030's gate). Leaf-ceiling work reconciled the old 64/150 mismatch; the page records the equality rather than
  a gap, and admits that
  whether it is reachable in a running app has not been observed here — `group.members()` on a group with a pending
  commit reflects the *committed* tree (P03-035's "excludes pending" clause), so the ceiling that bites is the
  committed roster's size, not the size after the adds.
* **The DS never stores it.** Measured, **1** roster-shaped column exists on the three MLS lifecycle tables and it is
  `leaf_count`, a counter, not a digest; the leaf-set bytes are returned to the client, parsed by
  `MlsNativeCommittedLeafSetCodec`, epoch-checked, and used to reconcile the local device directory. So the roster
  digest has no server-side twin to be rewritten *by*, and equally no server-side record a second device can compare
  against. Both halves of that sentence matter: the box's "cannot be rewritten by the server" is currently satisfied
  by absence, which is not the same as satisfied by authentication.

## 5. Why the box's mechanism is excluded rather than merely undone

OpenMLS 0.9.2 does have the thing the box describes — `set_safe_aad(items)`, whose staged items are assembled into the
authenticated data by `crate::framing::safe_aad::assemble_authenticated_data`, i.e. policy bound by
`ComponentId` rather than by an opaque blob. It is compiled out: the API sits behind
`#[cfg(feature = "extensions-draft")]`, and `native/mls-core/validate.sh` fails the build if the resolved feature
graph contains `extensions-draft` at all (it is one of the strings in that script's `forbidden` alternation, alongside
`all-ciphersuites` and `test-utils`). Measured, that leaves **0** extension-carrying calls in production native.

So P04-004's implementation decision is not "add a field"; it is "either relax a deliberate dependency guard and
take a draft extension surface into the product, or carry the policy in a structure the group signs itself". Both
options have to answer a second question the tree currently dodges — a `group_id` is opaque bytes to the DS, so any
policy an app writes into group state is something the DS cannot interpret *and* cannot veto; that is exactly why
P04-001's ADR keeps authority in SQL. This page takes no position; it records the two doors and leaves the box open.

## 6. The acceptance precondition, as a measurement

The box may be checked off when **all four** of these read differently from today. Each is a number, each is derived
by this gate, and the gate fails if the checkbox moves while they do not:

| today | required | why |
| --- | --- | --- |
| group context extensions carried: **0** | ≥ 1, and a policy field inside it | without a carrier there is nothing for the group state to authenticate |
| `policy`/`roster` columns in the tree: **0** | a versioned policy field, or an explicit decision that the digest *is* the version | "admin policy version" currently has no representation to staleness-check |
| roster columns on the lifecycle tables: **1** (`leaf_count`) | a digest column, or a documented client-only scope | a per-device comparison needs a server-visible value, otherwise "cannot be rewritten" stays an argument from absence |
| the 64 / 150 pair | reconciled — leaf-ceiling work now pins both layers at 150 | the historical mismatch is closed; a future cap change must move both layers together |

## Layer status

**Layer status.** `gradle`: ran on 2026-11-17 on the owner's machine, and it came back red. `./gradlew
:core:crypto:jvmTest :core:domain:jvmTest :core:data:jvmTest :feature:chat:impl:jvmTest` → **BUILD FAILED in 1m 25s**
at `:core:domain:jvmTest`, with `180 tests completed, 1 failed` —
`SealedTimelineOpenerTest > aProgressOnlyEmissionReusesTheOpenedFrameWithoutWalkingMessagesAgain`,
`java.lang.AssertionError` at `SealedTimelineOpenerTest.kt:57`. `:core:crypto:jvmTest` and `:core:data:jvmTest` were
`UP-TO-DATE` and `:feature:chat:impl` stopped at `compileKotlinJvm`, so no `feature/*` result file exists. The two
filters that name this box's Kotlin arms both came back green: `:core:crypto:jvmTest --tests
"*MlsTransportEnvelopeTest"` → `BUILD SUCCESSFUL in 12s`, and `:core:data:jvmTest --tests
"*MlsIncomingMessageProcessorTest" --tests "*MessageSendConfirmationTest" --tests "*MlsAtomicCommitTest"` →
`BUILD SUCCESSFUL in 8s`. Aggregate of the recorded result files under `core/*/build/test-results`: **1491 tests,
11 failed** over 6 modules. The red test caches opened plaintext across timeline emissions
(`core/domain/.../usecase/SealedTimelineOpener.kt:102` reuses a frame when `previousFrame.sourceMessages ===
timeline.messages`); that module had never been run on this work, so it is a first-run finding and not something
P04-004 caused. Re-run alone the next day — `:core:domain:cleanJvmTest :core:domain:jvmTest --tests
"*SealedTimelineOpenerTest" --no-build-cache` — it reproduced inside the class: `18 tests completed, 1 failed`,
`BUILD FAILED in 29s`, so it is neither a stale-XML artifact nor an ordering effect of the 6-module run; the
`1491 / 11` figure above therefore still cannot be attributed, and only this class's `18 / 1` is measured. Its
cause is read from source and named on this page because it is the same shape of gap this box is about — a promise
in a comment that the code below it does not keep: `SealedTimelineOpener.kt:80` documents `cachedFrame` as "one
frame-level fast path avoids walking every message on an outbox-only emission", but the reuse at `:122` sits
*below* the `timeline.messages.none { it.content is MessageContent.Encrypted }` scan at `:105`, and the only path
above it (`:102`) demands `keyState == null`, which `rememberSuccessfulFrame` (`:187-195`) never stores for a frame
that contained sealed rows. A `:core:domain` patch for it was committed the same day (AUDIT-394) and the owner's
rerun on 2026-11-17 came back green: `./gradlew :core:domain:cleanJvmTest :core:domain:jvmTest --no-build-cache` →
**BUILD SUCCESSFUL in 30s** (`19 actionable tasks: 9 executed, 10 up-to-date`), which is the whole module, the
formerly failing class included. The same rerun also attributed the `1491 / 11` — all eleven of them, by the date on
each result file, because a `--tests` filter writes only the task it ran and leaves every other task's XML in place:
1 was this test; 4 sit in `core/data/build/test-results/iosSimulatorArm64Test/`, stamped **11-01 15:58**, in a
directory whose class names resolve to **0** files in this tree (there is no `iosTest` source set under
`core/data/src/`); 5 are `MetoDatabaseMigrationTest` under `testAndroidHostTest` at **11-11 19:38** — the
`sqliteJni` gap `scripts/selftest` records against itself; and the last, `MlsPastEpochSecretCleanupTest >
foregroundRegistryIsBoundedAndDoesNotGrowWithStaleInput` (`expected:<256> but was:<0>`), was
`testAndroidHostTest/TEST-…MlsPastEpochSecretCleanupTest.xml` at **11-14 19:25**. Today's `:core:data:jvmTest
--tests "*MlsPastEpochSecretCleanupTest" --rerun-tasks` → **BUILD SUCCESSFUL in 1m 7s** (30 of 30 tasks executed,
fresh `jvmTest` XML at 13:52). The provenance is named, not guessed — the red XML is a faithful record of `d5bdae5c`
(2026-11-14 16:15:14 +0000, which introduced the test, the `MAX_REGISTERED_GROUPS = 256` cap and the
`liveUpdates.isAppInForeground` trigger) and was written ten minutes later; `48442e6f` (2026-11-15 10:16:06 +0000,
"run background cleanup observer in current scheduler") is what it was missing — it dropped the
`CoroutineStart.UNDISPATCHED` start and the construction-time owner baseline on the production side and swapped
`advanceUntilIdle()` for `runCurrent()` in the test. So the red is stale in the precise sense: it describes a tree
one fix commit behind. The whole host batch carries that same 11-14 19:25 stamp, so every `testAndroidHostTest`
figure from it predates both `48442e6f` and `0627f9d` (2026-11-15 23:08:32 +0000), which touched this same area.
It has since: `bash scripts/selftest` on 2026-11-17 → **TOTAL 584 tests, 0 failed, 0 errors, 0 skipped (76
classes)**, every step `BUILD SUCCESSFUL`, and inside that run the host target reports
`MlsPastEpochSecretCleanupTest 2 tests 0 failed` — the class holds exactly 2 `@Test` methods, so that line is the
whole class and not a subset. The MLS rows this box leans on came back in the same batch: `MlsAtomicCommitTest 30`,
`MlsCommittedLeafSetTest 6`, `MlsGroupStateDeletionTest 11`, `MlsDeviceLifecycleCoordinatorCatchUpTest 3`,
`RoomMlsAtomicCommitStoreTest 5`, `MlsRemoteRejectionTest 5` — each `0 failed`. What the box still lacks is not a
run result: it is a carrier. The aggregate was never a run — it was four task kinds spanning 16 days (AUDIT-396). It
is recorded on
this page because it is the same shape of gap this box is about, not because P04-004 owns the fix. `cargo`: ran on
2026-11-17 in `native/mls-core` — `./validate.sh` → `test result: ok. 36 passed;
0 failed`, `PASS: forbidden-feature scan and clonable detection probe`, `PASS: Rust validation and Kotlin binding
generation completed.` — and the same build warned that `require_expected_aad`, `release_application_plaintext` and
`ContextMismatch` are never used, which §2.1 reads as an absent caller rather than an absent check. Every
OpenMLS sentence above is quoted from the pinned `v0.9.2` source read from a tarball fetched from the allowed host,
and from `native/mls-core/src/` — no other box's test figure is borrowed as support for it. `unit-test`: the tools
suite ran on 2026-11-17 (`Ran 820 tests`, OK), the run that carries this gate's 27 cases; it covers the gates
staying honest, not the protocol.
`device`: none; nothing here was observed on a phone. `probe`: not run — §4's reachability claim would need a
65-leaf group, which needs P04-006's Add batching to exist first.

## What is deliberately not claimed

No claim that this page closes P04-004, and no claim that it *should*: the acceptance's carrier does not exist.
No claim that the per-message AAD is weak — it is the strongest binding in the tree; the claim is narrower, that it
is not group-state authentication. No claim about whether a future cap/ceiling split is reachable at runtime, only that
nothing in `tools/` reconciles the two numbers. No claim that `extensions-draft` could not be enabled, only that
`validate.sh` currently forbids it. The live read-back below is schema evidence with a date and says nothing about
behaviour.

**Live read-back (2026-11-17, `select`-only, project `wflcfgmqwymgqnuuxwqc`).** Two catalog reads, no DDL, no row
contents. Column census over the five lifecycle relations: `mls_conversation_groups` has **5** columns of which
exactly **1** matches `policy|admin|roster|leaf` (`leaf_count`); `mls_group_commit_events` has **12** columns and
**0** such matches — the roster digest has no server-side column, as §4 says; `mls_group_commit_acknowledgements`
**7**/**0**, `conversations` **10**/**0**, `conversation_participants` **11**/**0** (its authority is the `role`
column, which the pattern deliberately does not count as a *policy* column because the box's word is a version).
Across all of `public`: **0** columns whose name contains `policy`, **0** containing `roster`, `role` present on
exactly **2** relations (`conversation_participants` and its index), and **1** function whose *name* mentions policy
— `signal_presence_policy_change`, a presence RPC, unrelated to membership. The box's "admin policy version" is not
absent by oversight of a query; it is absent from the deployed schema.
