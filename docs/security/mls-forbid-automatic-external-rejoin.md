# P04-065 — no external rejoin path; rejected-Commit recovery is explicit

**Box:** `P04-065 [IMPL]` — *Forbid automatic external rejoin on invalid-commit or undecryptable-message events.*
**Acceptance:** *recovery is an explicit user-visible action, and GroupInfo is checked against local pins and authenticated commit history before use (RFC 9750 §5.3.4).*

Re-measured 2026-11-17 after P04-064 landed and its focused owner-reported JVM filters passed.
The P04-064 Devices recovery action is explicit, but is not an external rejoin and never reads
GroupInfo. No P04-065 GroupInfo path or device run exists. Every figure below is pinned by
`tools/verify-mls-forbid-automatic-external-rejoin.py`.

## The short answer

The external-rejoin half remains safe by absence: there is no `GroupInfo` carrier or external-join
entry path in the native crate. The positive UI clause is no longer absent: P04-064 adds one
user-confirmed Devices action for an ordered Commit this device rejected. That action does not use `GroupInfo` and cannot rejoin a removed member.

P04-065 remains open because the P04-064 action is not the P04-059 external/fork recovery path,
and there is still no GroupInfo validation against local pins and authenticated commit history.
The relevant distinction is now measured rather than inferred from a zero-action census. The
implementation action is `RecoverRejectedMlsCommitsClicked`; it is user-confirmed and targets only
an ordered Commit already rejected by this device.

## Half one: the forbidden path does not exist

An **external rejoin** (RFC 9750 §5.3.4) is joining a group you have left or been removed from,
using a `GroupInfo` the DS serves, without a Welcome. The distinguishing capability is
`GroupInfo` — a commit that references it, or an OpenMLS `StagedExternalJoin`.

Measured across `native/mls-core/src/**/*.rs`:

| symbol | occurrences |
|---|---|
| `GroupInfo` | **0** |
| `new_from_group_info` | **0** |
| `StagedExternalJoin` | **0** |
| `external_commit` | **0** |
| `external_commit_builder` (OpenMLS 0.9.2) | **0** |
| `join_by_external_commit` (deprecated OpenMLS API) | **0** |
| `ExternalAdd` | **0** |

The native crate has exactly two ways into a group, and both are the legitimate ones:

- `StagedWelcome::new_from_welcome` — join from a Welcome (`lifecycle.rs:526`), keyed to the
  accepted commit (`P04-063`)
- `process_message` — the existing member's path (`lifecycle.rs:843`)

There is no third. `native/mls-core` never deserialises a `GroupInfo`, so a DS that served a
malicious or rolled-back one would be serving it to a client with no code to read it.

Kotlin side, for completeness: **0** carriers name an MLS `GroupInfo` or an external join
(`mlsGroupInfo`, `MlsGroupInfo`, `newFromGroupInfo`, `externalJoin`). The **12** `GroupInfoScreen` /
`GroupInfoRoute` hits in `feature/groups/` are the group-details **UI screen** and have nothing to
do with the MLS protocol object. Counting them would have inflated this page by an order of
magnitude and meant the opposite of what it says; the gate counts the MLS names, not the screen.

## Half two: the explicit action is specific, not external recovery

P04-064 now provides one user-visible recovery action in Devices. The button requires a separate
confirmation and invokes the joined-group scan only after acceptance. Its path searches for an
ordered Commit rejected by this device, then prepares a locally generated self-update and submits a
supersede for that exact sequence. Owner-reported focused coordinator, cadence, security-center and
Devices JVM tests passed; that evidence is recorded under P04-064.

| P04-064 recovery wiring | occurrences |
|---|---|
| explicit rejected-Commit recovery action | **1** |
| Devices button dispatch | **1** |
| ViewModel confirmation handler | **1** |

This action does not consume `GroupInfo`, rejoin an externally removed member, or offer a
GroupInfo-based recovery path. It therefore does not establish the P04-065 requirement to validate
GroupInfo against local pins and authenticated commit history before using it. The `GroupInfo`
carrier count in Kotlin remains **0**. P04-059 now has **2** orchestration `readd`/`reboot` call sites
in `MlsForkRecoveryCoordinator`, but the production executor is unavailable and no native recovery runs. The separate P04-064 button must not be counted as the missing external/fork-recovery path.

## What actually happens today

The invalid-commit path does refuse, and refuses specifically. `MlsAtomicCommitRefusal` has **3**
members and every write stage can produce one; `MlsAtomicCommit` raises `AtomicCommitAbort` with
exactly that value at **5** sites (`:570`, `:598`, `:609`, `:621`, `:630`).

This atomic refusal path does **not** itself recover. A refusal ends in
`MlsAcceptedGroupCommitResult.Refused`, which the caller folds into `keepSealed`; the separate
P04-064 recovery action may later be invoked by the user to inspect the rejected sequence and
prepare a local replacement. There is no automatic retry, rejoin, or epoch re-resolution.

The distinction matters for scheduling: this box is not only "add a guard to stop an auto-rejoin".
The P04-064 rejected-Commit action is now manual, but P04-065 still needs the P04-059 external/fork
recovery action and its GroupInfo validation before it can be used. The gate keeps that gap visible
rather than treating a different recovery mechanism as equivalent.

## What closes this box

1. **The action:** `P04-059`'s user-visible bounded fork/external-recovery procedure. P04-064's
   rejected-Commit button is explicit but is not this GroupInfo-based recovery path.
2. **The check:** before any external join can consume a `GroupInfo`, validate it against local pins
   and authenticated commit history. No `GroupInfo` representation or check exists today; the pins
   in `P04-034` cover leaf credentials, not a `GroupInfo`.

The GroupInfo half does not exist in the current tree. `P04-059` now has orchestration call sites
(`tools/verify-p04-fork-detection-not-built.py` measures **2**) but still needs a wired native executor
and GroupInfo validation against local pins. The owner-reported pinned Rust validation now passes on the current baseline; the blocker
is missing implementation and its authenticated-history contract, not toolchain availability. P04-021's
typed-refusal work is adjacent, but does not supply these GroupInfo/recovery operations.

## What must not be recorded

- **Not** "automatic rejoin is prevented." It is prevented because there is no rejoin. A
  guard-shaped sentence over an absent feature is the answer that reads best and means least.
- **Not** "GroupInfo is validated against pins." No `GroupInfo` is ever read, so nothing validates
  one. The `GroupInfoScreen` is a UI screen; its name is a coincidence, not evidence.
- **Not** "P04-065 recovery is explicit." The P04-064 rejected-Commit path is explicit, but it is
  not the missing GroupInfo-based external/fork recovery policy. Sealed-and-silent remains the
  response on this separate P04-065 path.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | read and measured |
| Rust baseline validation | owner-reported **38/38 tests passed**, default build and binding generation passed; no P04-065 path exists to exercise |
| Kotlin P04-065 integration build | **not run** |
| Postgres | not involved |
| device | not exercised |

The owner ran `native/mls-core/validate.sh` on this baseline: **38/38** Rust tests passed, the
default-feature build and Kotlin binding generation passed; four dead-code warnings and missing
ktlint auto-format were non-fatal. No P04-065 external-rejoin code or device scenario was exercised.
The source figures are static measurements; the P04-064 focused host tests remain bounded evidence,
not an external-rejoin or GroupInfo-validation test.

## Related

- `P04-058` — fork **detection**, which does not exist (`verify-p04-fork-detection-not-built.py`).
- `P04-059` — bounded fork **recovery**, which is what would make the action in step 1 real.
- `P04-060` — the sealed-but-unlabelled behaviour this page's second half extends.
- `P04-063` — the Welcome binding, the only group-entry path that exists.
- `P04-021` — the blocked native surface these boxes wait on.
