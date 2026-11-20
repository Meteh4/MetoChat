# P04 manual device runbook — the thirteen `[OWNER]` scenarios

- **Roadmap tasks:** P04-040 … P04-052 (thirteen `[OWNER]` boxes; **P04-053 does not exist**)
- **Status:** Procedure. **No scenario has been run.** Nothing in this file is evidence.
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
