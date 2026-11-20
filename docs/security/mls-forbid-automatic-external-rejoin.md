# P04-065 — nothing rejoins automatically, because nothing can rejoin at all

**Box:** `P04-065 [IMPL]` — *Forbid automatic external rejoin on invalid-commit or undecryptable-message events.*
**Acceptance:** *recovery is an explicit user-visible action, and GroupInfo is checked against local pins and authenticated commit history before use (RFC 9750 §5.3.4).*

Measured 2026-11-17 against the shipped tree, no build. Every figure below is pinned by
`tools/verify-mls-forbid-automatic-external-rejoin.py`.

## The short answer

Both halves of the acceptance hold, and **both hold vacuously**. The tree has no external-rejoin
path, so it cannot rejoin automatically; and it has no UI recovery action, so "explicit
user-visible" describes nothing yet.

That is not a criticism of the code. It is a statement about what the box is measuring. A rule
that forbids a behaviour is only meaningful when the behaviour exists, and here neither the
forbidden path nor its permitted alternative is built.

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

## Half two: there is no explicit action either

The acceptance's positive clause asks for recovery to be a *user-visible action*. Measured across
`feature/`, `shared/` and `androidApp/`:

| carrier | occurrences |
|---|---|
| `MlsRecoveryAction` | **0** |
| `recoverGroup` | **0** |
| `RepairGroup` | **0** |

**0** UI surfaces offer the user a way to repair a group. So a user whose group is broken has no
button to press — because there is nothing behind one.

This is the same asymmetry `P04-060` recorded: the message is kept **sealed**, which is the
conservative half, and nothing tells the user why or offers a next step.

## What actually happens today

The invalid-commit path does refuse, and refuses specifically. `MlsAtomicCommitRefusal` has **3**
members and every write stage can produce one; `MlsAtomicCommit` raises `AtomicCommitAbort` with
exactly that value at **5** sites (`:570`, `:598`, `:609`, `:621`, `:630`).

What it does **not** do is recover. A refusal ends in `MlsAcceptedGroupCommitResult.Refused`, which
the caller folds into `keepSealed`. No retry loop, no re-join, no epoch re-resolution — and that is
*correct* behaviour for this box, achieved by omission rather than by design.

The distinction matters for scheduling: this box is not "add a guard to stop an auto-rejoin". It is
"build the recovery action, then keep it manual". The gate holds the box open until the action
exists, so nobody can close it by observing that nothing auto-rejoins today.

## What closes this box

1. **The action:** a user-visible recovery entry point (`MlsRecoveryAction` or equivalent), which is
   `P04-059`'s bounded fork-recovery procedure.
2. **The check:** that action must verify `GroupInfo` against local pins and authenticated commit
   history **before** consuming it. Today both halves of that check are also missing — the pins
   exist for leaf credentials (`P04-034`), not for a `GroupInfo`.

Neither is buildable in this environment: `P04-059` needs `readd`/`reboot` call sites
(`tools/verify-p04-fork-detection-not-built.py` measures **0**), and those need native exports that
`P04-021` is blocked on.

## What must not be recorded

- **Not** "automatic rejoin is prevented." It is prevented because there is no rejoin. A
  guard-shaped sentence over an absent feature is the answer that reads best and means least.
- **Not** "GroupInfo is validated against pins." No `GroupInfo` is ever read, so nothing validates
  one. The `GroupInfoScreen` is a UI screen; its name is a coincidence, not evidence.
- **Not** "recovery is explicit." There is no recovery. Sealed-and-silent is the absence of a
  policy, not a policy.

## Layer status

| layer | state |
|---|---|
| Kotlin source | read and measured |
| Rust source | read and measured |
| Rust build | **not run** |
| Kotlin build | **not run** |
| Postgres | not involved |
| device | not exercised |

Nothing on this page was executed. The figures are source measurements.

## Related

- `P04-058` — fork **detection**, which does not exist (`verify-p04-fork-detection-not-built.py`).
- `P04-059` — bounded fork **recovery**, which is what would make the action in step 1 real.
- `P04-060` — the sealed-but-unlabelled behaviour this page's second half extends.
- `P04-063` — the Welcome binding, the only group-entry path that exists.
- `P04-021` — the blocked native surface these boxes wait on.
