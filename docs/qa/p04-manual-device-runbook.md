# P04 manual device runbook — the thirteen `[OWNER]` scenarios

- **Roadmap tasks:** P04-040 … P04-052 (thirteen `[OWNER]` boxes; **P04-053 does not exist**)
- **Status:** Procedure. **No scenario has been run.** Nothing in this file is evidence.
- **Scheduling (2026-11-24):** deferred — the owner has no third device on hand and no disk space
  for an emulator, so the run waits until the owner returns home and equips another Android device.
  No implementation task waits on this runbook; the only dependent box is itself a manual multi-device
  scenario.
- **Evidence handling:** follow `docs/qa/manual-evidence-workflow.md` — artefacts live outside the
  Git tree (e.g. `~/MetoChatEvidence/`), and only identifiers and results are committed.
- **Configuration this runbook assumes:** `MAX_PAST_EPOCHS = 5` (`native/mls-core/src/operational_policy.rs:16`),
  the 28-day / 25-stock / 10-threshold KeyPackage policy, and the 150-leaf ceiling — all from ADR 0078.

## Why this file exists

These thirteen boxes cannot be closed by any static gate: they need two accounts, more than one
device, and a person watching. The roadmap records them as `[OWNER]`, and the tracking table covers
them with a single range row because they share one blocker: a human with the hardware.

That is honest but not actionable. A person opening P04-042 cannot tell from the roadmap what
"supported out-of-order messages" means in this build, or what a pass looks like. This runbook turns
each box into steps, a prediction drawn from the source, and a result slot.

**A prediction that turns out wrong is a finding, not a failed test.** Several of these predictions
come from reading code, not from running it; where the code says one thing and the device says
another, the device is right and the page that recorded the prediction must be corrected.

---

## Before the first scenario

| requirement | why | check |
|---|---|---|
| two accounts | every scenario is a group | both can sign in |
| three devices (or three emulators) | "multiple devices" is in P04-040's text | each can run the app |
| one device that can be taken offline | P04-048 | airplane mode works |
| a way to read the server's ciphertext | P04-041's second half | Supabase table access |
| a way to submit a raw commit | P04-046, P04-047 | authenticated call, or a script |
| ~2 hours | scenarios build on each other | — |

Run them **in order**. P04-041 needs the group from P04-040; P04-044 needs the members it removes.
Skipping ahead leaves a scenario without its precondition.

---

## P04-040 — create a synthetic group with two accounts and several devices

**Prediction:** every eligible leaf joins the same epoch; the member set equals the intended device list.

1. Sign in on device **A** (account 1) and device **B** (account 2). Add a third device **C** to account 1.
2. From **A**, create a group and add account 2 and device C.
3. On each device, open the group and read the epoch.
4. Compare the member list on each device against the devices you intended to add.

**Pass:** all three report the same epoch, and each lists exactly the intended devices.
**Record:** epoch on each device; member list as shown on each; screenshot per device.
**Likely failure to watch for:** a device added after the group's last commit receives future epochs
but no past ones — if C cannot read a message sent before it joined, that is expected (ADR 0078 §2),
not a failure of this scenario.

---

## P04-041 — send a sequence, check the ciphertext is not a static epoch key

**Prediction:** recipients open the sequence; the server's stored ciphertext differs per message.

1. On **A**, send six messages in a row.
2. Confirm **B** and **C** open all six, in order.
3. Read the stored ciphertext for those six messages in Supabase.
4. Compare the ciphertext bytes of message 1 against messages 2–6.

**Pass:** all six open, and no two messages share identical ciphertext bytes.
**Record:** the six ciphertext values (or their first 32 bytes and a SHA-256 of each); which opened where.
**Note:** identical ciphertext for same-length identical plaintext is the signature of a static
epoch-wide key. That is the failure this box exists to catch.

---

## P04-042 — out-of-order delivery and duplicate commits

**Prediction:** each message and each epoch effect commits exactly once.

1. On **A**, send messages 1, 2, 3.
2. Hold message 2 at the server (or deliver 3 before 2 by whatever mechanism is available).
3. Deliver 2 afterwards.
4. Deliver commit message 1 twice.

**Pass:** messages 1–3 all appear, once each, in the right conversation order; the duplicate commit
produces one epoch advance, not two.
**Record:** the order they appeared in; the epoch after step 3 and after step 4.
**Source basis:** `MlsIncomingMessageProcessor` keeps a sealed row for a replay
(`MlsIncomingReceiveResult.Replayed`) rather than advancing.

---

## P04-043 — add a member while another device prepares a message

**Prediction:** the racing device either refreshes safely before serializing, or keeps the bytes it
already serialized.

1. On **B**, begin composing a message (do not send).
2. On **A**, add a new device to the group (epoch advances).
3. On **B**, send the composed message.

**Pass:** B's message either fails with a typed reason and re-prepares, or sends against the epoch it
prepared — either way, no message is silently lost.
**Record:** what B showed; the epoch B sent against; whether A/C could open it.
**Source basis:** `MlsOutgoingMessageSender` returns `GroupUnresolved` rather than re-encrypting
(`:335`), and a stale epoch returns the fieldless `Refused` at `:475-482` — so a typed refusal is the
predicted outcome, not a silent drop.

---

## P04-044 — remove a member, then send

**Prediction:** the removed leaf cannot open the new message.

1. With A, B, C in the group, remove device **C** from **A**.
2. From **A**, send a message.
3. Attempt to open it on **C**.

**Pass:** A and B read it; C cannot, and says so.
**Record:** what C displayed; the epoch of the removed device vs the message.

---

## P04-045 — revoke one device while the account's other device stays

**Prediction:** only the revoked leaf loses future epochs.

1. Account 1 has devices A and C in the group.
2. Revoke device **C** (not A) from account 1.
3. From B, send a message.

**Pass:** A opens it; C does not; A is not affected by C's revocation.
**Record:** which devices opened it; whether A's member state changed.

---

## P04-046 — commit from a non-admin or non-member

**Prediction:** server authorization and client validation both reject it.

1. Capture a commit from a legitimate member.
2. Re-submit it as a non-admin, then as a non-member (a device that left).

**Pass:** both are rejected at the server; if one reaches a client, the client rejects it too.
**Record:** the server's error code for each attempt; any client-side display.
**Source basis:** `MlsRemoteRejection` maps commit-acceptance refusals to typed codes; ADR 0068 holds
the admin-authority SQL.

---

## P04-047 — replay a commit or Welcome into another context

**Prediction:** authenticated context validation rejects it.

1. Take a valid commit from group **X**.
2. Submit it to group **Y** (a different group at a compatible epoch).
3. Take a valid Welcome for device D and deliver it to device E.

**Pass:** both rejected, with a typed reason, and no state change in the target group.
**Record:** the error displayed; the target group's epoch before and after.
**Source basis:** ADR 0077 §"commit ordering"; `lifecycle.rs` compares the exact group id at **6**
boundaries.

---

## P04-048 — offline across epochs, reconnect inside the window

**Prediction:** authorized messages become readable; no commit gap is trusted.

1. Take **C** offline.
2. Send **4** messages from A (fewer than `MAX_PAST_EPOCHS = 5`).
3. Bring C online.

**Pass:** C opens all four without a gap being skipped.
**Record:** epochs advanced while offline; what C opened; time to catch up.
**Then repeat with 6 messages** — that is P04-049.

---

## P04-049 — exceed the retention limit

**Prediction:** the result matches the documented FS/history trade-off, not an unexplained failure.

1. With **C** offline, send **6** messages (more than `MAX_PAST_EPOCHS = 5`).
2. Bring C online.

**Pass:** the older messages are unavailable with a **stated reason**, and the app keeps working for
future epochs. An unexplained failure is a fail.
**Record:** how many C opened; the exact wording shown; whether C could still send.
**This is the scenario that tunes ADR 0078 §2.** If the boundary behaves differently from 5, ADR 0078's
number is wrong and should be corrected, not the observation.

---

## P04-050 — open historical messages from a sender who later left

**Prediction:** the result matches the documented pin/membership-history policy.

1. Send messages from **B**.
2. Remove **B** from the group.
3. On **A**, reopen the old messages.

**Pass:** the old messages open (they were received while B was a member), and nothing claims B can
send now.
**Record:** what opened; any label about B's membership state.
**Related:** P04-035 records that a *departed* sender's historical authenticity has no independent
evidence — the message opens because it was already decrypted, not because history was re-verified.

---

## P04-051 — link a new device, inspect old and new history

**Prediction:** unavailable old epochs are labelled accurately; future epochs work.

1. Link a new device **D** to account 1 after the group has history.
2. Open the group on D; scroll to old messages.
3. Send a new message from A.

**Pass:** D shows old messages as unavailable **with a label**, and opens the new one.
**Record:** the exact label; how far back D can read.

---

## P04-052 — the 150-leaf ceiling

**Prediction:** size and latency at the ceiling are recordable; simulation limits are stated.

1. Build a group as close to **150** leaves as the available hardware allows.
2. Record commit payload size and processing latency at the largest size reached.
3. State plainly how many leaves were real devices and how many were simulated.

**Pass:** the numbers are recorded **and** the limits are admitted. Claiming untested devices passed is
a fail regardless of the numbers.
**Record:** leaf count, real vs simulated, payload bytes, latency, device model.
**Why it matters:** this measurement sets the P00-013 revisit threshold. ADR 0078 §4 declines to invent
a number until this runs.

---

## Recording a result

For each box, commit **only** an entry in the roadmap box's note of this shape:

```
MEASURED <date>: <pass|fail>; leaves/epochs/bytes as applicable; evidence id <id>
```

Evidence identifier points at the local artefact per `manual-evidence-workflow.md`; the artefact itself
stays out of Git.

If a scenario was not run, say so. **An unrun scenario recorded as passing is the one error this
runbook cannot survive** — it would close a box on nothing.

---

# The seven other `[OWNER]` boxes

Thirteen boxes cover `P04-040`…`P04-052`. **Seven more** carry the same label and are **not** the
same kind of unrun. Sorting them is the difference between "we need hardware" and "there is nothing
to test yet", and those two must not be recorded as the same state.

| box | class | why |
|---|---|---|
| `P04-054` | **runnable** | Realtime hint/cache after a removal — the token and policy path exists |
| `P04-056` | **runnable** | no legacy static-epoch fallback — the refusal paths exist |
| `P04-061` | **runnable** | forced fork merge — `merge_pending_commit` is called at **4** sites |
| `P04-066` | **runnable** | DS-ordered commit every client rejects — the supersede column exists |
| `P04-062` | **NOT BUILT** | split-view detection — **0** detectors in the tree |
| `P04-067` | **NOT BUILT** | external rejoin — **0** external-commit, reinit or join-by-external paths |
| `P04-057` | **reading** | an M04 review — no device needed at all |

`tools/verify-p04-owner-box-classification.py` re-derives this split on every run.

## Run only the four

### P04-054 — removed member's Realtime hint after the token lifetime

**Prediction:** future epoch secrets are unavailable; residual hint exposure is recorded as a limit.

**The wait is one hour, and it is not a guess.** `docs/security/revocation-latency.md` measured the
access token live on 2026-11-16: `jwt_exp` of **one hour**, rotation enabled. Nothing in this
repository closes a socket, so a device removed at T keeps its subscription — and whatever hints it
receives — until the token it opened with expires at T+1h. `realtime-authorization-cache-limits.md`
§1 cites this box for exactly that number and says its cache lifetime is "read from the channel code
rather than observed on a wire" until this scenario runs.

1. Remove device **C** at a recorded time **T**.
2. Leave **C** online and sending nothing. Do **not** close the app — closing it may drop the socket
   and destroy the observation.
3. From **A**, send messages at T+5m, T+30m and T+70m.
4. On **C**, at each of those times, record whether any hint arrived and whether the message opened.

**Pass:** C cannot derive any new epoch at any point, and the hint window closes at or before T+1h.
Any hint received after the removal is written down as a limit, not denied.
**Record:** T, the three observation times, what C received at each, and the time the last hint
arrived. If hints stop before T+1h, record when — that is a better number than the token bound and
this box exists to produce it.
**Note:** if the app is backgrounded and the OS kills the socket, the observation is lost rather than
passed. Say so and re-run.

### P04-056 — a failed commit must not fall back to legacy ciphertext

**Prediction:** the message stays blocked/pending with a typed reason.

**What a typed reason looks like here.** `MlsOutgoingCommitResult` has **6** outcomes and only one of
them is success, so "blocked with a reason" is checkable rather than vague:

| outcome | what it means | what you should see |
|---|---|---|
| `Committed` | the only success | message goes out |
| `ProviderPending` | provider flush or confirmation not established | pending; safe recovery may remain blocked |
| `LocalCommitUnknown` | local commit may have persisted; no safe retry established | blocked; do not overwrite the outbox from memory |
| `Refused` | **fieldless** — see P04-022 | blocked, but the reason is lost |
| `GroupUnresolved` | no GroupId/checkpoint to prepare against | blocked with its own reason |
| `CredentialChangeBlocked` | an unapproved credential change | blocked, review needed |

A `Refused` here is a **partial** pass: the message did not leak, but the reason was thrown away one
line after it was logged. Record which of the six you got.

1. Force a commit failure — take the network down mid-commit, or revoke the sender's KeyPackage first.
2. Observe the outbox entry: which of the six outcomes it is, and whether it retries.
3. Confirm no ciphertext reached the server.
4. Repeat with the group unresolvable (delete the local GroupId) and with an unapproved credential.

**Pass:** a typed outcome other than `Committed`, no ciphertext on the wire, and the message still
recoverable — not silently dropped.
**Fail:** anything appears as legacy group ciphertext on the wire, **or** the message disappears from
the outbox with no outcome at all.
**Source basis:** `MlsOutgoingMessageSender.kt:172` states no legacy fallback is exposed, and `:226`
says an unresolved group "blocks the message with its own reason instead of degrading to the legacy
group cipher". Both are claims this scenario tests rather than trusts.

### P04-061 — force two devices to merge conflicting commits

**Prediction:** the fork is detected, reported, and recovered through the documented procedure.

`merge_pending_commit` is called at **4** sites (`lifecycle.rs:849`, `send.rs:1738`,
`send.rs:2932`, `transport_aad.rs:165` — the production merge is `commit_group_pending`, the
others are test-backed call sites), so the mechanism that would resolve a conflict exists. What this scenario
adds is whether it is reached when two devices actually race.

1. Take two devices offline. 2. Have each commit a membership change from the same epoch.
3. Bring both online in sequence.

**Pass:** the second commit is refused or resolved by the supersede path, the group continues, and
every device ends at one epoch. **Record:** the recovery steps actually taken, in order — this box's
acceptance says the evidence must record them.

### P04-066 — a commit the DS orders but every client rejects

**Prediction:** the group recovers through the supersede path rather than getting stuck.

**The supersede reference is recorded but not confirmed — that is what this scenario probes.**
`20270118131700_mls_group_commit_sequence.sql:6` says the migration "records the supersede reference
but does not infer that a client-side confirmation occurred", and `:11` adds `supersedes_seq` with a
same-group FK at `:45-50`. So the server can express "this commit replaces that one" without knowing
any client accepted it. Whether the group actually recovers is a client-side fact, and only a run
produces it.

1. Post a commit that is ordered by the DS but invalid to clients.
2. Confirm every client rejects it. 3. Send a legitimate commit afterwards.

**Pass:** the next legitimate commit supersedes the rejected one and the group proceeds.
**Record:** the `supersedes_seq` of the recovery commit against the rejected one's `commit_seq`, and
whether every device ends at the same epoch. **If the group gets stuck, that is the finding** — the
acceptance is about recovery, not about the rejection.

## Do not run these two — nothing is built

`P04-062` and `P04-067` are **`[OWNER]` boxes whose subject does not exist in this tree**:

- **P04-062** asks that a DS showing different commit histories to different leaves be *detected*.
  Nothing in `core/` or `native/` compares what one leaf was told with what another was told —
  **0** split-view detectors. There is no observation to make.
- **P04-067** asks that a rolled-back GroupInfo during an **external rejoin** be refused. This build
  has no external-commit, reinit, or join-by-external path at all — **0** of each. A device cannot
  attempt a rejoin that the client cannot perform.

Recording either as "tested" or "blocked on hardware" would both be wrong. They are **`[IMPL]` work
wearing an `[OWNER]` label**: someone must build the path before a person can exercise it. Closing
them needs the feature first, then this runbook section promoted to a scenario.

### Two `[IMPL]` boxes are in the same state, and the label hides it

`P04-062` and `P04-067` are visible as unbuildable because they also carry `[OWNER]`. Two code
boxes are **equally unbuilt** and look like ordinary work:

| box | what is missing | measured |
|---|---|---|
| `P04-058` | **OPEN / PARTIAL** — accepted-Commit echoes are fetched, pinned, verified, compared, and same-epoch suspicion is persisted and shown in Devices; incoming catch-up fails closed, but already-applied local Commits are not rolled back or globally gated, and no controlled fork evidence/recovery exists | echo publication declarations/call sites **14**, local accepted-Commit echo call sites **6**, production comparison **1**, durable incident writes **1**, Devices renderers **1**, divergence branches **4**, `readd`/`reboot` **0** |
| `P04-059` | **OPEN / NOT IMPLEMENTED** — bounded recovery: `readd` for a small known divergent set, `reboot` otherwise, stop after 2 attempts | `readd`/`reboot` calls **0**, attempt bound **0** |

The trap here is subtle and worth stating exactly, because the tree looks like it has the
ingredient. `get_mls_group_commit_events` **is** a real RPC and `loadGroupCommitEventPage` **does**
call it — that is `P03-049`'s catch-up path, reading the log to apply what was missed. And
`MlsDeviceLifecycleCoordinator.kt:920` **does** compare an event's claimed prior epoch against the
local one — but it is a staleness skip inside that loop, stepping over a later event in the same page
that claims an epoch behind local so the cursor can advance. Its own comment says *"advancing this DS
cursor does not advance MLS"*. **Neither reads the log to notice a disagreement.**

`epoch_authenticator` is the tell. ADR 0077 says members echo the commit hash they merged and compare
`epoch_authenticator` out of band; ADR 0078 §2 builds the recovery table on top of that. That value
appears **0** times outside the vendored crate. `accepted_commit_hash`, which appears 14 times, is a
different thing: the SHA-256 of the incoming commit, checked to prove the bytes you were handed are
the bytes you were told about. It cannot detect that two devices merged *different* commits at the
same epoch — which is the definition of a fork.

The `fork-resolution` feature **is** enabled (`native/mls-core/Cargo.toml:19`), so the OpenMLS
capability is available and simply unused. That is what makes this worth writing down: nothing blocks
the work except doing it.

`tools/verify-p04-fork-detection-not-built.py` re-derives every figure above.

## P04-057 needs no device

It asks the owner to record what M04 says about MC-003, MC-007, MC-018 and MC-024. That is reading
and writing, not testing. It can be done at a desk, and it is the only one of the seven that could
close today.
