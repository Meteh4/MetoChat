# Fork detection and bounded recovery are decided, enabled, and not built

**Boxes:** P04-058, P04-059. **Written:** 2026-11-17. **Status:** both **`[ ]` open, NOT BUILT.**
**Owned by:** `tools/verify-p04-fork-detection-not-built.py`.

ADR 0077 orders commits and says how a fork is *detected*: members echo the commit hash they merged
and compare `epoch_authenticator` out of band. ADR 0078 §2 decides what to do once one is found —
`readd` for a small known divergent set, `reboot` otherwise, and stop after **2** failed attempts
rather than looping. Both ADRs are accepted. The OpenMLS feature they need, `fork-resolution`, is
enabled in `native/mls-core/Cargo.toml:19`.

The tree now has a **native echo crypto prototype**, but still no fork detection or recovery. In
addition to the SHA-256 fingerprint accessor and debug probe, native code can frame an echo and sign
or verify it against a caller-supplied device-key fingerprint. This primitive is uncompiled and
untested in the current change, is not wired to a DS-accepted event or the client's pinned-key
store, and has no Kotlin publisher or peer exchange. A pure Kotlin comparator now classifies
already-authenticated statements, but has no production caller; it does not prove that the
caller-supplied sequence/hash is the event the DS accepted. There are still no production peer
echoes, cross-device comparison calls, surfaced divergence verdicts, `readd`/`reboot` calls, or
bounded recovery attempts.

MEASURED: native authenticator reads = **1** (`send.rs` fingerprint accessor); fingerprint exports = **1**;
debug-probe reads = **1**; pure Kotlin comparator definitions = **1** (unwired); production echo publishers/comparison calls = **0 / 0**; `readd`/`reboot` call sites = **0**;
fork-recovery attempt bounds = **0**; `get_mls_group_commit_events` RPC call sites = **1** (catch-up, P03-049);
local-epoch-vs-event comparisons = **1** (a staleness skip, not a divergence report);
production divergence-surfacing symbols (`Divergen*`, `ForkDetected`, `EpochMismatch`) = **0** (the comparator's unconsumed verdict type is excluded)

## 1. Why this is not "half done"

Two things in the tree look like the missing pieces and are not.

### The commit log is read — for a different purpose

`get_mls_group_commit_events` is a real RPC and `MlsDeviceDirectorySource.loadGroupCommitEventPage`
calls it. That is `P03-049`'s catch-up path: fetch the ordered log, apply the commits you missed,
advance the cursor. It answers *"what happened while I was away?"*

A fork is a different question: *"did another device merge a different commit at the epoch I
already merged?"* Answering it requires comparing **your own** post-merge state against the log,
not advancing through the log.

### One comparison exists and it is not this one

`MlsDeviceLifecycleCoordinator.kt:920`:

```kotlin
if (localEpoch != null && event.claimedPriorEpoch < localEpoch) {
    afterSequence = event.commitSeq
    continue
}
```

This is a **staleness skip**. A page is selected at the epoch held when the request began; if an
earlier event in that page was applied, later candidates claiming its old prior epoch lose without
another native merge attempt. The comment directly above says it: *"Advancing this DS cursor does
not advance MLS."* The event is stepped over and the loop continues. Nothing is reported. A fork
would be reported.

### `accepted_commit_hash` is not `epoch_authenticator`

`accepted_commit_hash` appears **12** times in `lifecycle.rs` and is easy to mistake for the ADR's value. It is the
SHA-256 of the incoming commit, checked so that the bytes being merged are the bytes that were
acknowledged (`lifecycle.rs:413-434`, `:629-647`, `:791-796`). That is sender-binding and tamper
detection for **one** commit.

`epoch_authenticator` is the post-merge authenticator OpenMLS derives from the group state. Two
devices can each hold a *valid, hash-verified* commit at the same epoch and still have merged
different ones. Comparing commit hashes cannot see this, because there is no single hash to compare
against — that is exactly what the authenticator is for. The native layer now exposes a SHA-256
fingerprint accessor (`send.rs:467-508`), and the debug-only probe reads it once. The fingerprint is
not published, compared with another device, or checked against the DS log, so this is visibility
plumbing rather than a fork detector.

## 2. What building it would require

A complete detector/recovery protocol is still not written. The earlier native baseline was
reported to compile and test, but the newly added echo primitive has not been compiled, formatted,
or tested. The missing pieces include binding a statement to a DS-accepted event, using the
client's actual pinned-key source, authenticated exchange, peer comparison, surfaced divergence,
and recovery—not merely access to the local fingerprint.

| piece | where it would go | why it is not a one-liner |
|---|---|---|
| Read the local `epoch_authenticator` | `native/mls-core` | **Implemented as one-way SHA-256 fingerprint**; the raw value never leaves Rust |
| Publish/compare it out of band | authenticated peer exchange plus local checkpoint | must bind group, epoch, commit identity and device signature; a DS row alone can equivocate |
| Classify divergence | client | "small known set" is a policy decision ADR 0078 makes in prose, not a number |
| `readd` / `reboot` | `native/mls-core` | both need fresh KeyPackages and a group rebuild respectively |
| The 2-attempt bound | durable client state | must survive process restart; a counter reset per launch is not a bound |

The last row is the one that turns this from a code task into a design task: a bound that resets on
relaunch is not a bound.

## 3. What a reader should conclude

`P04-058` and `P04-059` are **not** waiting on hardware, and not on measurement. They are waiting on
an implementation that does not exist, of a policy that is already decided. Anyone scheduling them as
verification work — running a device matrix, checking a build — will produce no result, because the
code path they would exercise is absent.

Contrast with `P04-061`, which *is* runnable: `merge_pending_commit` is called at **3** sites, so the
mechanism that would resolve a conflict during a forced merge race exists and can be exercised. The
difference between 058/059 and 061 is the difference between "not built" and "built, unrun".
