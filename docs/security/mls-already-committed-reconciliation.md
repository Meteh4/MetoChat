# P04-025 — `AlreadyCommitted` as confirmation, not a second commit

**Box:** P04-025 (`MetoChat_E2EE_Remediation_Roadmap.md`). This page measures the box; it does not close it.

**Demand.** Handle AlreadyCommitted as confirmation/reconciliation rather than a second commit.

**Acceptance.** Duplicate publication does not advance the epoch twice or create a second membership record.

**Verdict — left OPEN on purpose.** The string `AlreadyCommitted` does not exist in this tree. Neither does any
equivalent spelling (`already_committed`, `ALREADY_COMMITTED`): **0** occurrences across 1 435 production Kotlin and
SQL files. So the box cannot be "implemented" as written, and the interesting question is what the tree does
instead — because a duplicate commit *is* handled, just not under that name, and not in a way a caller can tell
apart from a fresh one.

The acceptance is what makes this box worth measuring, and it is where the finding sits. Two distinct guards are
asked for:

1. **No second membership record.** This holds, and it holds at the storage layer. A partial unique index on
   `(conversation_id, group_id, commit_hash)` refuses the second row outright, and the RPC additionally looks the
   hash up before inserting and returns the existing receipt.
2. **No epoch advanced twice.** This does not hold as a statement about the ledger, because the ledger has no
   authoritative "current epoch" to advance. What the tree enforces instead is the weaker claim that a commit
   advances *relative to the epoch it claims to come from*.

That difference is the finding, and it is not pedantic: it is the difference between "the group is at epoch 7" and
"somebody once asserted that epoch 6 was current".

## 1. What the tree does with a duplicate commit

The dedupe is real, and it is layered — worth stating precisely, because the page's verdict would be wrong if it
were not:

**The RPC looks the hash up first.** `accept_mls_group_commit` selects the existing ledger row by
`commit_hash = lower(p_commit_hash)` after decoding the commit and recomputing its SHA-256 on the server
(`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:175-190`). The client's digest is never trusted;
the DS recomputes it from the exact decoded bytes.

**A match is returned, not re-inserted.** If the row exists and every bound field agrees — epoch, claimed prior
epoch, supersedes sequence, commit bytes, welcome, sender, device, key packages — the function returns that row's
receipt and `return`s. The guard opens at
`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:177`) and the return is at
`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:190`. No second `insert` runs. That is the
"confirmation" half of the demand, done properly.

**A mismatch is a typed refusal.** If the hash matches but any bound field disagrees, it raises `EM019`
(`mls_commit_conflict`), which the client maps to `MlsRemoteRejection.AcceptCommitConflict` with
`MlsFailureCode.ForkSuspected`. It does not silently accept the new shape.

**The storage layer is the backstop.** A unique constraint on `(conversation_id, group_id, commit_hash)`
(`supabase/migrations/20261114143610_mls_group_lifecycle.sql:42`) means two concurrent calls carrying the same
commit cannot both insert, regardless of the read-then-write window above it.

So: duplicate *publication* of the same bytes creates no second record. The acceptance's first clause holds.

## 2. Why "no second membership record" is not enough

The record is not the membership. `mls_group_commit_events` is a ledger of accepted commits; the membership is
`leaf_count` on `mls_conversation_groups` plus the recipient devices the RPC claimed, and the actual MLS tree state
lives on the client.

The guard that protects the ledger row is keyed on the commit hash — that is, on the exact bytes. And the exact
bytes are precisely what changes the moment the client builds a second attempt:

- A retry of the *same* staged native commit reuses the same operation and therefore the same bytes. The hash
  matches, the receipt comes back, the client commits. Correct.
- A retry that re-enters `ensureConversation` after a process restart builds a **new** native group
  (`MlsDeviceLifecycleCoordinator.kt:244`), which produces a different commit and a different hash. The hash dedupe
  does not fire, because it is not the same commit.

That second path is the box's real subject, and nothing in the tree distinguishes it from the first.

## 3. The epoch is asserted, not checked

`accept_mls_group_commit` validates epoch *shape*: `p_epoch` must equal `p_claimed_prior_epoch + 1`
(`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:128`). Its own comment says this plainly —
"This is shape checking, not MLS validation: the client remains responsible for proving local epoch adjacency."

What it never does is compare the claimed epoch against anything the server knows. It cannot: `mls_conversation_groups`
stores `conversation_id`, `group_id`, `created_by`, `leaf_count`, `created_at` — and **no epoch column**
(`supabase/migrations/20261114143610_mls_group_lifecycle.sql:7-16`). The ledger records every epoch that was ever
accepted; `commit_seq` is allocated as `max(commit_seq) + 1`
(`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:212`), so it orders commits but does
not constrain epochs.

The consequence, stated as a testable property: two commits claiming the same prior epoch can both be accepted,
each producing its own ledger row and its own `leaf_count` increment, and the server will not notice. The second
insert only fails if the bytes happen to be identical — which they are not, by construction, when a new native
group is built.

## 4. What the client does guarantee

The client is not passive here. Three real protections, each measured:

**Receipt equality before merge.** The staged commit is not merged natively until the DS receipt agrees with the
local projection on every field — group id, epoch, claimed prior epoch, commit sequence ≥ 1, no supersedes, a
non-blank `accepted_at`, and the commit hash case-insensitively equal to the locally computed one
(`MlsDeviceLifecycleCoordinator.kt:345-362`). A mismatched receipt discards the native candidate rather than
committing on it.

**One acceptance per process, and it is replayed before anything new.** A successful DS acceptance that cannot yet
be merged natively is held in memory (`MlsDeviceLifecycleCoordinator.kt:96`) and retried at the top of
`ensureConversation` *before* any new group is created or advanced (`MlsDeviceLifecycleCoordinator.kt:118-141`).
Nothing in this tree builds a second commit while an unresolved acceptance is waiting.

**Claimed packages are spent once.** The claim update requires `claimed_at is null`
(`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:230`) — **12** guard sites across
the migrations — so a duplicate commit that tried to re-claim the same packages gets `EE024`
(`key_package_unavailable`) rather than consuming them twice.

## 5. Why the box stays open, and what would close it

Two gaps, one on each side of the wire:

**The server has no epoch.** Without an authoritative current epoch on `mls_conversation_groups`, "does not advance
the epoch twice" cannot be enforced; it can only be approximated by refusing identical bytes, which is a different
property. A `check (p_claimed_prior_epoch = current_epoch)` under the group-row lock — the lock is already taken at
`supabase/migrations/20270118131700_mls_group_commit_sequence.sql:155` — would convert assertion into check.

**The client has no durable acceptance.** `acceptedPending` is an in-memory field with no persistence. If the
process dies between the DS acceptance and the native merge, the receipt is gone; the next `ensureConversation`
builds a fresh group, sends a different hash, and the server accepts a second commit for the same intent. The
in-memory replay protects a live process, not a restarted one.

Closing needs both, and the gate requires them as a list:

1. Give `mls_conversation_groups` an authoritative current epoch, and check `p_claimed_prior_epoch` against it under
   the group-row lock the RPC already takes.
2. Persist an accepted receipt so a restarted process resumes it instead of building a second group and a second
   commit.

Until then, `[ ]` is the honest state, and the gate enforces it.

## Layer status

- `static`: run — every figure on this page re-derived from the files by the gate named above.
- `gradle`: not run — no build or test execution in this environment.
- `cargo`: not run.
- `device`: not run.
- `probe`: not run / no live call — no Supabase request was made while measuring this box.

MEASURED: already-committed names in production=0; hash-equality dedupe sites=1; commit-hash unique constraints=1; commit-sequence allocation sites=1; epoch adjacency checks=1; authoritative epoch columns on the group row=0; claimed-at guards=12; client receipt equality fields=7
