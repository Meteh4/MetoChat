# P04-015 — the member-add transition and Welcome delivery

**Box:** P04-015 — left OPEN on purpose (the join half is enforced in native; the discovery half
has no server object to enforce it against)
**Demand:** Implement member-add transition with Welcome delivery only after commit acceptance.
**Acceptance:** the new leaf joins the same epoch the group merged and cannot be left with an
invalid group instance.
**Gate:** `tools/verify-mls-member-add-and-welcome-transition.py`
**Suite:** `tools/test_verify_mls_member_add_and_welcome_transition.py`
**Measured:** 2026-11-17

MEASURED: native checks binding the accepted Commit to the delivered Welcome = 4;
native epoch equality checks on the staged Welcome = 1;
native idempotent re-join branches for an already installed epoch = 1;
Kotlin call sites that hand a Welcome to native = 1;
commit-acceptance RPC calls that carry a Welcome in the same request = 3;
per-device Welcome pointer columns or tables in the MLS schema = 0;
server-side recipients per commit derived from a claimed KeyPackage = 1;
client catch-up loops that page the log to find a Welcome = 3;
client refusals that treat a redacted Welcome as a terminal defect = 1;
unit tests exercising the invitee join entry point = 6

## 1. What the acceptance asks, split where the tree splits it

The sentence holds two claims that two different layers answer, and the difference between them is
the whole finding of this page.

**The join half — "joins the same epoch the group merged" — holds.** Before native consumes a single
local KeyPackage it re-derives the hash of the commit bytes the Delivery Service accepted, parses
that commit, and requires the separately delivered Welcome to agree with it on three authenticated
projections: the same group, a sender index equal to the commit's sender, and a commit epoch that
advances by exactly one into the epoch the Welcome claims. Only then does it stage the join, and the
staged context must land on that exact epoch.

**The discovery half — "cannot be left with an invalid group instance" — is a property of the
reader, not of the log.** The schema stores no per-device Welcome pointer. An invitee learns that a
Welcome exists for it only by paging the commit log from `commit_seq = 1` and letting the server
decide, row by row, whether that row was addressed to it. The ordering the demand names is produced
by the client's catch-up loop; there is nothing in the database that could enforce it a second time.

That asymmetry is why the box stays open: the half that can be enforced is, and the half that cannot
is documented rather than claimed.

## 2. The join half: four bindings before any KeyPackage moves

`join_group` refuses to reach its staging step unless four separate agreements hold. Three of them
compare authenticated OpenMLS projections rather than caller-supplied values, so a Delivery Service
that substitutes a different commit cannot satisfy them even though it chooses which bytes the client
reads.

The first gate is structural and cheap: an accepted epoch of zero, empty or oversized Welcome bytes,
empty or oversized commit bytes, or a hash that is not 32 bytes is rejected before any parsing, at
`lifecycle.rs:424-431`. The hash is then recomputed from the bytes actually delivered at
`lifecycle.rs:936`, so the value the Delivery Service accepted is checked rather than trusted as
a label.

The four bindings that follow are the ones this box is about:

| # | Binding | Where | What it stops |
|---|---|---|---|
| 1 | commit hash equals the accepted hash | `lifecycle.rs:433-436` | a DS returning different bytes for one receipt |
| 2 | commit content type, group, and `epoch + 1 == accepted_epoch` | `lifecycle.rs:963` | a commit from a neighbouring epoch or foreign group |
| 3 | commit sender is a member, and it is also the Welcome's signer | `lifecycle.rs:455-471`, `lifecycle.rs:1063` | a Welcome produced by a different member than the commit |
| 4 | staged context group id and epoch equal the accepted values | `lifecycle.rs:1061` | a Welcome whose context disagrees after decryption |

The intent is written into the source where it belongs, immediately before the parse:
`lifecycle.rs:951` records that the server hash proves which commit bytes it ordered but not
that a separately supplied Welcome was produced by that commit, so the authenticated projections
have to agree before staging. That comment is the design decision, not a description of one.

Binding 4 is the one the acceptance names directly. The staged epoch must equal `accepted_epoch`
exactly — not at least it, not off by one — and the same comparison block caps the staged member
count against the operational ceiling at `lifecycle.rs:532-542`, so a Welcome that silently carries
an oversized roster is refused alongside an epoch mismatch.

A re-delivered commit does not get a second merge. When a group is already loaded at the accepted
epoch, `lifecycle.rs:477-500` routes to `already_applied_group_commit` instead of applying anything;
when it is loaded one epoch behind, the same block routes to `apply_existing_group_commit`. That is
what makes the acknowledgement path in §5 safe to retry: a crashed ack resumes into a replay
comparison, not into a duplicate join.

## 3. The discovery half: no Welcome pointer, and the schema says so

Twelve occurrences of `recipient_device_ids` and sixteen of `welcome` appear in the winning sequence
migration, and not one is an index or a column keyed by device. What exists instead is a per-row
projection. `20270118131700_mls_group_commit_sequence.sql:352` decides `welcome_for_me` with
three alternatives — the caller is the sender, the row carries no recipients at all (the legacy
shape), or the recipient array overlaps the caller's own devices — and
`20270118131700_mls_group_commit_sequence.sql:338` uses that same predicate to decide whether the
Welcome bytes are returned or blanked.

The byte accounting matches, which is the detail worth keeping:
`20270118131700_mls_group_commit_sequence.sql:358` charges the Welcome to the page's running
total only under the three-way predicate that decides whether those bytes will be sent. A redaction
that charged for bytes it did not return would make the reader's paging estimate wrong in exactly the
direction that stalls a catch-up.

On the client that produces three catch-up loops and a refusal. The loops page with
`source.loadGroupCommitEventPage(` at `MlsDeviceLifecycleCoordinator.kt:893-902`. The refusal is the
one path that consumes Welcome bytes: for a device with no local group, a blank Welcome is a
transport defect rather than a candidate to skip, logged with `GroupCommitWelcomeRedacted` and
returned as `Refused` at `MlsDeviceLifecycleCoordinator.kt:640-662`. An event not addressed to this
device, arriving while there is still no local group, is `Skipped` instead —
`MlsDeviceLifecycleCoordinator.kt:585`, with the predicate computed at
`MlsDeviceLifecycleCoordinator.kt:573` — which is what lets an invitee walk past every earlier
unrelated commit without treating any of them as a failed join.

That `Skipped` arm is load-bearing here in a way that is easy to miss. The page's argument is that an
invitee reaches its own Welcome by paging; if an unaddressed commit could read as a join failure, the
loop would stop before the row that matters.

## 4. Where the Welcome actually enters native

Only one call site hands Welcome bytes to the crate: `MlsDeviceLifecycleCoordinator.kt:681-691` passes
the decoded Welcome with the accepted epoch, the commit bytes, the hash, and the expected sender
identity. The same file has exactly one commit-acceptance RPC call, at
`MlsDeviceLifecycleCoordinator.kt:327-338`, and it carries the commit, its hash, the Welcome, and the
claimed prior epoch in one request — so "delivery" here is a single accepted row, not a commit
followed later by a Welcome. The commit is only merged locally after the receipt is checked, at
`MlsDeviceLifecycleCoordinator.kt:363-367`, which is the ordering the demand's first clause names.

Recipients are never taken from the caller. The array is built server-side, one entry per claimed
KeyPackage, at `20270118131700_mls_group_commit_sequence.sql:226-247`, with a row-count assertion at
`20270118131700_mls_group_commit_sequence.sql:242-246` that turns a stale or double-claimed package
into `key_package_unavailable` rather than a silently short recipient list. That is why the recipient
set is trustworthy enough to drive the redaction predicate in §3 — the value the reader filters on is
one the server derived, not one the sender declared.

The reader's own copy of the row is assembled at `MlsDeviceDirectorySource.kt:568-582`, which is also
where a blank Welcome becomes an empty string rather than a null — the shape the §3 refusal tests.

## 5. What is deliberately not claimed

The strongest reading of the acceptance — that no new leaf can ever be left with an invalid group
instance — is **not** established here, and the measured zeroes are the reason.

**0** per-device Welcome pointer columns or tables in the MLS schema. There is no `pending_welcome`,
no `welcome_for_device`, and no device-keyed index over the commit log. An invitee that stops paging
— because it is offline, or because its own loop errors — has no server-side marker that will resume
it. Recovery rests on the client retrying its page walk.

**6** unit tests invoke the invitee join entry point. `native.joinGroup(` is called once in production
and never from a test; the Kotlin doubles declare overrides, which is a declaration and not a call.
So the four bindings in §2 are read from source, not exercised by a test that would fail if one were
removed.

The acknowledgement table at
`20261114143626_mls_group_welcome_acknowledgements.sql:8-24` records that a join happened, not that a
Welcome is pending. Its header states the boundary honestly — a Delivery Service acceptance is not a
recipient join — and the client records the receipt before native joins and marks it joined only
afterwards, so an acknowledgement cannot run ahead of the join it attests. That is a receipt, not a
delivery guarantee.

Until the first zero changes, "cannot be left with an invalid group instance" describes what the
client does when it runs, not what the system prevents.

## 6. What ran

**Layer status.** Every verdict below is dated 2026-11-17 and describes what was executed.

- `gradle`: not run — no JDK here, so the coordinator's binding and receipt checks are read from source only.
- `cargo`: not run — no Rust toolchain, so `join_group`'s four comparisons are read, not executed.
- `unit-test`: this gate's own suite runs under `unittest`; no Kotlin or Rust test covers the join
  path (measured **0**).
- `device`: not attempted — nothing exercises an invitee receiving a redacted Welcome against a live project.
- `probe`: no live read; every figure here is re-derived from checked-in sources by the gate.

## 7. References

- `supabase/migrations/20270118131700_mls_group_commit_sequence.sql:226-247`, `:242-246`, `:338`, `:344-346`, `:349-353`
- `native/mls-core/src/lifecycle.rs:926`, `native/mls-core/src/lifecycle.rs:433-436`
- `native/mls-core/src/lifecycle.rs:449-454`, `native/mls-core/src/lifecycle.rs:455-471`
- `native/mls-core/src/lifecycle.rs:988`, `:532-542`, `:536-542`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:384`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:161`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:665`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:677`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:751`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:787`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/e2ee/MlsDeviceLifecycleCoordinator.kt:1383`
- `core/data/src/commonMain/kotlin/com/metoly/metochat/core/data/device/MlsDeviceDirectorySource.kt:660`
- `supabase/migrations/20261114143626_mls_group_welcome_acknowledgements.sql:8-24`
- `MetoChat_E2EE_Remediation_Roadmap.md` — P04-015 and the MEASURED note beneath it
