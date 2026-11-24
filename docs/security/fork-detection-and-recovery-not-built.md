# Fork detection and bounded recovery remain incomplete

**Boxes:** P04-058, P04-059. **Written:** 2026-11-17. **Status:** both **`[ ]` open, PARTIAL / NOT VERIFIED.**
**Measurement:** `tools/verify-p04-fork-detection-not-built.py`.

ADR 0077 orders commits and describes fork detection: devices echo the commit identity they merged and compare the post-merge `epoch_authenticator` out of band. ADR 0078 §2 decides recovery: `readd` for a small known divergent set, `reboot` otherwise, and stop after **2** failed attempts. OpenMLS's `fork-resolution` feature is enabled.

A new partial path now runs after a device applies an ordered DS-accepted Commit: it reads the local native authenticator fingerprint, signs an echo bound to the event's group, epoch, DS sequence, and commit hash, and asks the DS to store that opaque frame. The RPC checks that the tuple names an accepted event and that the publishing device is active and belongs to the conversation. The DS does **not** verify signatures or make a truth claim about state; signature verification must use the recipient's independently pinned device key.

The production lifecycle reads peer echoes, authenticates them against current active directory entries plus explicitly approved local key-history pins, and compares them. A same-epoch disagreement creates an internal `ForkSuspected` result and is durably recorded in the device-protected lifecycle record; the Devices security screen displays a local suspicion warning. The store has a bounded capacity of 256 unresolved incidents: a distinct new incident is refused at capacity rather than evicting an older warning, while a repeated observation for an existing conversation/epoch can still update it. If that refusal occurs, the lifecycle logs that persistence failed; it does not claim the warning is durable. A later complete, authenticated, consistent observation at that epoch or newer clears the active warning. If protected incident status cannot be read, the Devices screen now reports it as unknown rather than rendering an empty list as clean. Incoming catch-up fails closed, so new incoming content remains sealed when a fork is found. This is not a message-row label, and a locally originated Commit has already been applied before its comparison; that path records and displays suspicion but cannot roll back the Commit or yet gate every later operation. Missing, unapproved, stale, or malformed evidence remains inconclusive. Echo publication is best-effort after native application. No controlled multi-device or invalid-Commit evidence is claimed. Kotlin now orchestrates `readd`/`reboot` through `MlsForkRecoveryCoordinator` with a durable 2-attempt bound, but the production executor is `UnavailableMlsForkRecoveryExecutor` (`available = false`), so no recovery actually runs against native yet.

MEASURED: native authenticator reads = **1** (`send.rs` fingerprint accessor); fingerprint exports = **1**; native authenticator preflight reads = **2** (debug probe plus publication path); echo publication declarations/call sites = **14** (shared coordinator publisher called for inbound and local accepted Commits); pure Kotlin comparator definitions = **1**; production echo-comparator calls = **1**; local accepted-Commit echo call sites = **6** (including retry flushes); durable incident-record calls = **1**; Devices-screen incident renderers = **1**; internal divergence result/diagnostic branches = **4** (not controlled recovery); `readd`/`reboot` call sites = **2** (orchestration only; native executor unavailable); fork-recovery attempt bounds = **4** (limit constant + comparisons); `get_mls_group_commit_events` RPC call sites = **1** (catch-up, P03-049); local-epoch-vs-event comparisons = **1** (a staleness skip, not a divergence report); no controlled multi-device fork evidence is claimed.

## What the current path establishes

- The echo frame is produced only after native OpenMLS reports the target epoch durable and only from an event delivered by the ordered commit log.
- The signature binds group, account/device identity, accepted epoch, DS commit sequence/hash, and the native epoch-authenticator fingerprint.
- The publishing RPC cross-checks the exact event tuple against the server's accepted commit row. The participant-scoped read RPC returns opaque frames with current directory fingerprints; production checks those against the active conversation directory and only authenticates peer signers whose current key is explicitly approved in local key history. The comparator is called after a successful publication/read round-trip. Missing or rejected peers remain explicit incomplete evidence.
- A publish failure does not undo a successfully applied Commit. The device can attempt publication again when the exact joined Welcome acknowledgement is retried, but there is not yet a durable publication retry queue.

`accepted_commit_hash` appears **14** times in `lifecycle.rs`. It proves which incoming bytes were accepted; it is not the post-merge `epoch_authenticator` and cannot establish whether two devices arrived at the same state.

## Remaining work and acceptance boundary

| Piece | State |
|---|---|
| Native authenticator fingerprint | Implemented; raw authenticator remains native-only |
| Echo signing and DS publication after an accepted Commit | Implemented as a partial, best-effort production path; backend migration still needs deployment and integration validation |
| Fetch peer echoes and resolve each signer against current locally pinned keys | Implemented and called after local publication; incomplete roster remains inconclusive |
| Verify each signed statement and call the comparator from production | Implemented; one production comparison call |
| Persist and surface same-epoch divergence | Protected local incident record + Devices security warning; incoming catch-up fails closed. Locally originated Commit already applied, so the warning does not yet gate every later operation. |
| Authorized `readd`/`reboot` recovery and durable 2-attempt limit | Orchestration + durable bound exist; native executor unavailable, so no recovery runs |
| Controlled two-device fork and invalid-Commit device evidence | Not run |

P04-058 stays open: peer evidence is compared and a durable local warning is surfaced, but the locally originated-Commit path does not gate every later operation and no controlled device run verifies detection or sealed-message behavior. P04-059 stays open until the executor reaches native `readd`/`reboot` and consumes the verdict end-to-end; orchestration and the attempt bound now exist, but `available = false` means no recovery runs. The existing user action only supersedes a Commit rejected by this device. The remaining work includes fail-closed lifecycle integration, controlled multi-device validation, and recovery—not merely a build/test run.
