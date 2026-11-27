# P04-026 — sending after a NotMember or revoked-device refusal

**Box:** P04-026 (`MetoChat_E2EE_Remediation_Roadmap.md`). This page measures the box; it does not close it.

**Demand.** Block sending after NotMember or revoked-device refusal.

**Acceptance.** repeated retry cannot bypass membership removal.

**Verdict — left OPEN on purpose.** This box inverts the pattern of the previous four. There, the guard existed and
was aimed at the wrong thing. Here the guard genuinely does not exist on the path the box names, and the reason it
is easy to miss is that an adjacent RPC has it.

The measurement is a single asymmetry inside one migration:

- `accept_mls_group_commit` (the membership-mutating RPC) checks the sender's device against
  `public.mls_devices` and raises `device_not_active` / `EE025` when the device is retired
  (`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:145-150`). It also re-checks every recipient
  device inside the KeyPackage claim loop (`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:236-238`).
- `commit_mls_message` (the message-sending RPC) checks **membership of the account** — a join against
  `public.conversation_participants` — and raises `conversation_not_found` / `EE007` when the caller is
  not a participant (`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:435`).
  It never touches `public.mls_devices`; zero occurrences in its 363-line body.

So a **removed member** is stopped at the server. A **revoked device whose account is still a member** is not.

## 1. What the acceptance actually asks, and why it is satisfied for one case only

"Repeated retry cannot bypass membership removal" is a statement about a loop: attempt, refusal, attempt again. It
holds when the refusal is both *durable* and *typed as permanent*.

For a removed member both halves hold. `EE007` is raised before the payload is parsed, so no retry can reach the
message-writing code. But the client does not map that code for this RPC at all:

`MlsRemoteRejection` has **0** entries keyed `"commit_mls_message", "EE007"` and **0** keyed
`"commit_mls_message", "EE025"`. The classifier falls through to `Unclassified`, whose declared policy is
`retryable = true` — "the safe default for uncertainty — a permanent answer here would drop work that a later
attempt can finish" (the same file's `Unclassified` note at line 214).

The server refuses every time. The client reads the refusal as transient. A message from a removed member therefore
lands in a retry loop that can never succeed, and the user is shown "sending" rather than "you are no longer in this
group".

For a revoked device there is nothing to refuse: the RPC would accept the message, because `commit_mls_message` does
not check device lifecycle at all.

## 2. The client-side checkpoint does not cover self-removal

It would be wrong to say the client is blind here. Every send resolves a committed leaf set and re-validates it
before the atomic write:

- `resolveOutgoingConversationLocked` re-enters native lifecycle, parses the committed leaf projection, loads the
  conversation directory and calls `resolveCommittedLeafSet`, which returns `null` unless the native leaf set and
  the active directory agree **exactly** (`MlsDeviceLifecycleCoordinator.kt:522`, `:572`, whose leaf set keeps only
  `DeviceLifecycle.Active` rows — `MlsCommittedLeafSet.kt:71`).
- `validateCommittedLeafSet` re-runs that check after native preparation and before the outbox write, so a directory
  change that arrived mid-send blocks the write rather than sealing against a stale epoch.

That is a real protection, and for *other* members' changes it is sufficient: a leaf that disappeared from the
directory makes the equality fail and the send is blocked.

It is not sufficient for this box, for two reasons:

**The sender's own row is the one that matters, and its absence is not distinguished.** `directoryLeafSet` builds
the expected set from `DeviceLifecycle.Active` rows only. If the sending device's row flips to `revoked` while the
account stays a participant, the expected set shrinks — but nothing in the comparison says *which* leaf was lost, so
the outcome is a generic null and a generic `InvalidInput` log line rather than "this device was retired".

**Local state is not the authority on a server-side removal.** A removed member's `conversation_participants` row is
deleted server-side. The local directory read may still return the cached conversation, and the local MLS group state
is intact — a removed member's device has no way to learn it was removed except by trying to send and reading the
answer. Which brings the finding back to §1: the answer is `EE007`, and the client calls it retryable.

## 3. What the server does guarantee

Not nothing — the asymmetry is a real defence for the case the box names first:

- **Removed members cannot write.** `commit_mls_message` joins `conversation_participants` on the
  authenticated user under `for update of c` (`20270118131700_mls_group_commit_sequence.sql:435`), so
  the check is serialised: the guard at `20270118131700_mls_group_commit_sequence.sql:439` and the
  raise at `20270118131700_mls_group_commit_sequence.sql:440` run inside that lock.
  that lock.
`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:430` states the intent: membership is checked
*before* the
  opaque payload is parsed, so a non-participant cannot learn suite or transport details by probing.
- **Retired devices cannot mutate membership.** `accept_mls_group_commit` raises `EE025` for the sender
(`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:150`) and re-checks each recipient inside the claim
loop (`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:236`), so a revoked device cannot add a
  leaf and a revoked recipient cannot be added.
- **`EE025` is permanent in the classifier.** Both `AcceptDeviceNotActive` and `AckDeviceNotActive` carry
  `retryable = false` (`MlsRemoteRejection.kt:197` and `MlsRemoteRejection.kt:200`).

## 4. The classifier has no entry for this RPC at all

It is not only EE007 and EE025. `commit_mls_message` can raise **four** distinct SQLSTATEs — `EE007`, `EM015`,
`EM027` and `EM401` — and `MlsRemoteRejection` keys **none** of them to that RPC: **4** unmapped refusals, and by
consequence zero mapped ones. Every failure the send path can produce is therefore `Unclassified`, whose single
entry declares `retryable = true` (`MlsRemoteRejection.kt:216`).

The rejection table is not sparse; it declares **16** retryable entries across the other RPCs, because each of them
was measured and named. The send path simply has no rows. So from the client's side there is no difference between
"the network is down", "you were removed from this group", and "your device was revoked" — all three are retryable
and all three read as `RemoteRefused`.

The gap is precisely one function: the message send path inherited the membership check and not the device check.

## 5. Why the box stays open, and what would close it

Two changes, one per side of the wire, and neither is speculative:

1. **Map the answer on the send path.** Add `"commit_mls_message", "EE007"` and `"commit_mls_message", "EE025"` to
   `MlsRemoteRejection` as permanent refusals with their own codes, and make the send path mark the conversation
   as left/blocked instead of scheduling another attempt. Until then the classifier's own default policy turns a
   permanent refusal into an unbounded retry.
2. **Check the device on the send path.** Add the `mls_devices` lifecycle test that
   `accept_mls_group_commit` already performs, so a revoked device whose account is still a member is refused at
   `commit_mls_message` rather than accepted.

The first is one table entry and one policy decision; the second is a handful of lines in a function that already
takes the group lock. Both are measurable, which is why the gate can hold this box open honestly rather than by
assertion.

## Layer status

- `static`: run — every figure on this page re-derived from the files by the gate named above.
- `gradle`: not run — no build or test execution in this environment.
- `cargo`: not run.
- `device`: not run.
- `probe`: not run / no live call — no Supabase request was made while measuring this box.

MEASURED: device-lifecycle checks in the send RPC=0; device-lifecycle checks in the accept RPC=2; membership check sites in the send RPC=1; send-RPC refusals with no client mapping=4; unclassified-by-default rejection policy=1; permanent device refusals in the classifier=2; retryable rejections declared=16
