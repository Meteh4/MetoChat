# Fork detection and bounded recovery remain incomplete

**Boxes:** P04-058, P04-059. **Written:** 2026-11-17. **Status:** both **`[ ]` open, PARTIAL / NOT VERIFIED.**
**Measurement:** `tools/verify-p04-fork-detection-not-built.py`.

ADR 0077 orders commits and describes fork detection: devices echo the commit identity they merged and compare the post-merge `epoch_authenticator` out of band. ADR 0078 §2 decides recovery: `readd` for a small known divergent set, `reboot` otherwise, and stop after **2** failed attempts. OpenMLS's `fork-resolution` feature is enabled.

A new partial path now runs after a device applies an ordered DS-accepted Commit: it reads the local native authenticator fingerprint, signs an echo bound to the event's group, epoch, DS sequence, and commit hash, and asks the DS to store that opaque frame. The RPC checks that the tuple names an accepted event and that the publishing device is active and belongs to the conversation. The DS does **not** verify signatures or make a truth claim about state; signature verification must use the recipient's independently pinned device key.

This is not a detector yet. A participant-scoped peer-echo read RPC and a local authenticator for rows against the current active directory plus explicitly approved key-history pins now exist, but the production lifecycle does not call them or feed their output to the comparator. No divergent state is surfaced or recovered. Echo publication is best-effort after durable native application. Its presence is evidence that the local publication leg exists—not evidence of peer agreement, event freshness, or fork freedom. No live multi-device or invalid-Commit evidence is claimed.

MEASURED: native authenticator reads = **1** (`send.rs` fingerprint accessor); fingerprint exports = **1**; native authenticator preflight reads = **2** (debug probe plus publication path); echo publication declarations/call sites = **6** (one coordinator production path); pure Kotlin comparator definitions = **1** (unwired); production echo-comparator calls = **0**; `readd`/`reboot` call sites = **0**; fork-recovery attempt bounds = **0**; `get_mls_group_commit_events` RPC call sites = **1** (catch-up, P03-049); local-epoch-vs-event comparisons = **1** (a staleness skip, not a divergence report); production divergence-surfacing symbols = **0**.

## What the current path establishes

- The echo frame is produced only after native OpenMLS reports the target epoch durable and only from an event delivered by the ordered commit log.
- The signature binds group, account/device identity, accepted epoch, DS commit sequence/hash, and the native epoch-authenticator fingerprint.
- The publishing RPC cross-checks the exact event tuple against the server's accepted commit row. The participant-scoped read RPC returns opaque frames with current directory fingerprints, and the local authentication helper reports missing rows separately while refusing stale, unapproved, mismatched, or invalid signatures. Neither read nor authentication helper is wired to a production comparator yet.
- A publish failure does not undo a successfully applied Commit. The device can attempt publication again when the exact joined Welcome acknowledgement is retried, but there is not yet a durable publication retry queue.

`accepted_commit_hash` appears **12** times in `lifecycle.rs`. It proves which incoming bytes were accepted; it is not the post-merge `epoch_authenticator` and cannot establish whether two devices arrived at the same state.

## Remaining work and acceptance boundary

| Piece | State |
|---|---|
| Native authenticator fingerprint | Implemented; raw authenticator remains native-only |
| Echo signing and DS publication after an accepted Commit | Implemented as a partial, best-effort production path; backend migration still needs deployment and integration validation |
| Fetch peer echoes and resolve each signer against current locally pinned keys | Read RPC and pin-authentication helper implemented; no production caller |
| Verify each signed statement and call the comparator from production | Native verification helper implemented; production comparator call remains absent |
| Surface same-epoch divergence and block unsafe continuation | Not implemented |
| Authorized `readd`/`reboot` recovery and durable 2-attempt limit | Not implemented |
| Controlled two-device fork and invalid-Commit device evidence | Not run |

P04-058 stays open until independently authenticated peer evidence is compared and divergence is surfaced, with freshness/completeness limits made explicit. P04-059 stays open until an authorized recovery consumes that verdict and the attempt bound survives restart. The remaining work is implementation and live validation—not merely a build/test run.
