# P04-060 — incoming content stays sealed; fork suspicion is group-level, not message-level

**Box:** P04-060 — **OPEN / PARTIAL**. The incoming row is not dropped. It is kept sealed: if ordered catch-up refuses, no plaintext is released. A persisted, locally authenticated same-epoch disagreement is now shown in the Devices security screen. The particular message row is not yet labelled with that reason, and no controlled fork run is claimed.

**Acceptance:** the client blocks or labels messages received while a fork is unresolved instead of dropping them silently.

**Gate:** `tools/verify-mls-unresolved-fork-incoming-behavior.py` measures the receive-result handling, the fork verdict references, and the durable/group-level signal. It must not mistake a group-level suspicion for proof that every message row has a fork label.

---

## Incoming behavior

`DefaultMlsIncomingMessageProcessor` calls `MlsIncomingLifecycle.synchronizeAcceptedEvents` before native decryption. If ordered catch-up returns `false`, the processor calls `keepSealed(base, existing)` and does not call the native application receiver. Existing released plaintext is preserved; an unreleased incoming row remains encrypted. It is not rewritten as `Unsupported` and is not deleted.

After successful catch-up, the coordinator may attempt a scheduled immediate self-update before returning. It now rechecks the captured account/device and the same-instance observed-fork/uncertain-Commit barriers and readable verdict before and after that attempt. An applied update that observes divergence, or an ambiguous acceptance/flush, therefore cannot reuse the earlier catch-up success to authorize the application receive in that invocation. Direct Welcome join has the corresponding postflight. This is a preflight, not an atomic fence with native receive: another instance, an already-started operation, process death or a later race can still bypass it. A `false` result may follow an already-applied Commit; it is not a rollback claim.

The current result boundary is still coarse: `MlsIncomingReceiveResult.Refused` and `RecoveryNotReady` share one handling arm. That arm records the existing refusal observation and keeps the row sealed. Therefore the message row itself cannot say whether catch-up stalled because of a peer fork, ordinary refusal, or startup recovery.

## What a peer-echo disagreement now does

After an accepted event is applied, the production lifecycle publishes the local signed echo, fetches active peer rows, validates signer pins and signatures, and compares authenticated statements. Same-epoch disagreement produces `MlsAcceptedGroupCommitResult.ForkSuspected`; ordered catch-up logs the stable refusal and returns `false` before the receive path can decrypt a message.

The comparison also attempts to record a bounded incident in the owner/device-bound protected lifecycle record. The security snapshot carries readable active incidents to the Devices screen, which displays a warning containing only the conversation-id suffix, epoch, and divergent-peer count. A later matching echo does **not** automatically clear that warning; authorized resolution is not implemented. Missing, rejected, stale, or malformed peer evidence remains incomplete and cannot clear or confirm consistency. Persistence can fail and the local stores do not provide a cross-instance transactional fence.

This is **suspicion**, not proof of a malicious Delivery Service. The warning is at the conversation level, not attached to a particular message. A locally originated Commit is already durably applied before its echo comparison; that path records and displays a suspicion but cannot roll back the Commit or globally gate all later operations. Incoming catch-up does fail closed when it observes the disagreement.

## Acceptance boundary and remaining work

| Concern | Current state |
|---|---|
| Do not drop incoming encrypted content | Kept sealed; no plaintext is released when catch-up refuses |
| Detect authenticated same-epoch peer disagreement | Production echo comparator returns `ForkSuspected` |
| Persist the suspicion across process restart | Owner/device-bound protected lifecycle metadata |
| Show a person that a group needs attention | Devices security screen shows a local suspicion warning |
| Explain the reason on the specific message row | **Not implemented**; `Refused` and `RecoveryNotReady` remain collapsed |
| Block every subsequent operation after local-origin divergence | **Not implemented**; the local Commit has already been applied |
| Authorized fork-specific `readd`/`reboot` recovery and two-attempt bound | **Not implemented**; the existing user action only supersedes a locally rejected ordered Commit |
| Controlled two-device fork / invalid-Commit evidence | **Not run** |

P04-060 remains open until the row-level blocked/labelled behavior and controlled evidence exist. P04-058 remains open because locally originated divergence is not a global fail-closed state and the multi-device behavior has not been observed. P04-059 remains open because the bounded fork-specific recovery procedure is absent.

## Measurement

Current source figures: **4** incoming result types, **1** shared refusal/recovery handling arm, **14** adapter error members, **3** declared fork carriers, **8** production references to the verdict carriers, **3** atomic refusal members, **0** message-row fork result members, **1** protected incident write site, and **1** Devices-screen incident renderer. These are static source counts, not device evidence.

Run:

```sh
python3 tools/verify-mls-unresolved-fork-incoming-behavior.py
python3 -m unittest tools.test_verify_mls_unresolved_fork_incoming_behavior -q
```

The source check is not a Gradle test, a device observation, or proof that a backend migration is deployed. No message-level label, controlled fork, or successful fork recovery is claimed by this page.
