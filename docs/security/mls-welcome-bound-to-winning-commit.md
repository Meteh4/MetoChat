# P04-063 — a Welcome is bound to the bytes the DS handed over, and never to the commit that won

**Box:** `P04-063 [IMPL]` — *Bind each Welcome to the exact winning commit hash rather than only an epoch number.*
**Acceptance:** *a Welcome for a losing or superseded commit is discarded and cannot initialize a member (RFC 9750 §5.2.3).*

Measured 2026-11-17 against the shipped tree, no build. Every figure below is pinned by
`tools/verify-mls-welcome-bound-to-winning-commit.py`.

## The short answer

The client checks **a** commit hash, and the check is real — but it is a **self-consistency**
check, not a winner check. `join_group` proves that the commit bytes it was handed hash to the
hash it was told. It never proves that those bytes are the commit the DS **ordered**, and it
cannot, because the value it compares against arrives in the same envelope as the bytes.

So a Welcome for a **superseded** commit would be accepted, provided the sender was coherent about
which commit they were superseding.

There is a second, sharper hole: `get_mls_group_commit_events` returns **every** commit in the
group's log, superseded ones included, with their Welcome. Nothing marks a row as superseded to the
reader.

## What the server does right

The acknowledgement RPC is careful, and it is the part that works:

```sql
select e.group_id, e.epoch, e.commit_hash, e.conversation_id, e.recipient_device_ids
  into event_group, event_epoch, event_hash, ...
  from public.mls_group_commit_events e
 where e.id = p_receipt_id
 for update;
...
if event_group <> p_group_id or event_epoch <> p_epoch or event_hash <> lower(p_commit_hash)
then raise exception 'mls_ack_mismatch' using errcode = 'EM023';
```

`20261114143626_mls_group_welcome_acknowledgements.sql:73-85`. A device cannot acknowledge a
commit it was not sent, and cannot acknowledge the right commit at the wrong epoch. That is a
**receipt** binding — the right shape for what it does.

It is not a **join** binding. Acknowledging is what happens after the join.

## The client check, read closely

`native/mls-core/src/lifecycle.rs:403-437`:

```rust
if accepted_commit_hash.len() != 32 { return Err(MlsNativeOutgoingError::InvalidInput); }
let computed_commit_hash = Sha256::digest(accepted_commit);
if computed_commit_hash.as_slice() != accepted_commit_hash {
    return Err(MlsNativeOutgoingError::WrongGroup);
}
```

This is the whole binding. Read what it establishes and what it does not:

| | |
|---|---|
| **establishes** | the commit bytes are intact and belong to the hash the caller supplied |
| **does not establish** | that the hash is the one the DS ordered |
| **does not establish** | that no other commit exists at this epoch, or was ordered instead |

`accepted_commit` and `accepted_commit_hash` are **separate parameters on the same call**, both
supplied by the same caller (`MlsDeviceLifecycleCoordinator.kt:674-683`). Hashing one and comparing
it to the other is a checksum. It cannot detect a substitution, because the substituter supplies
both.

## Where the hash comes from

`MlsDeviceLifecycleCoordinator.kt:628-633`:

```kotlin
val commitHash = event.commitHash.hexToBytes()?.takeIf { it.size == 32 }
    ?: run { groupId.fill(0); commit.fill(0); return@withContext Refused }
```

`event` is a `mls_group_commit_events` **row**, read by `get_mls_group_commit_events`. The hash is
whatever that row says. And the row is not selected for being the winner:

```sql
from public.mls_group_commit_events e
where e.conversation_id = p_conversation_id
  and e.claimed_prior_epoch >= greatest(coalesce(p_after_epoch, 0), 0)
  and e.commit_seq > greatest(coalesce(p_after_sequence, 0), 0)
```

`20270118131700_mls_group_commit_sequence.sql:347-351`. There is **no** `superseded_by is null`, no
`commit_seq = latest`, and no join against a resolution table — because **no such column exists**.
`supersedes_seq` points from a new row *back* to the row it supersedes, and the log reader does not
look at it at all.

## The consequence, stated plainly

A client that joins from a page of commit events walks the log in `commit_seq` order and will
process the **superseded** commit:

1. `commit_seq = 4` — Add Bob, epoch 8. DS-ordered. Bob's Welcome is `W4`.
2. `commit_seq = 5` — Add Bob, epoch 8, `supersedes_seq = 4`. DS-ordered after 4 was rejected.
   Bob's Welcome is `W5`.
3. `get_mls_group_commit_events` returns both rows. Both carry `commit_hash` and `welcome`.
4. Bob's device reads row 4 first, gets `W4`, and calls `join_group` with `acceptedCommit = commit4`,
   `acceptedCommitHash = hash4`.
5. The hash matches. `StagedWelcome::new_from_welcome` succeeds — `W4` *is* a valid Welcome for
   the epoch-8 group.
6. Bob joins the epoch that was superseded.

The `WrongGroup` refusal in step 5 happens only if the bytes are corrupt, the group id differs, or
the epoch differs. A superseded commit at the same epoch and group is, cryptographically, an
entirely valid commit. **That is why the DS's ordering has to be the authority, and why a checksum
cannot stand in for it.**

## What the DS would need to expose

The acceptance asks for the client to discard a Welcome for a losing commit. For that to be
possible at all, the log reader must be able to say which commit won. Today it cannot:

| needs | exists |
|---|---|
| a `superseded_by` / "this row lost" marker | **no** — `supersedes_seq` points backwards, and the reader ignores it |
| the reader filtering superseded rows | **no** — **0** predicates on `supersedes_seq` in the reader |
| a client check against DS order | **no** — `commit_seq` is read and displayed, never compared against a rival |

`grep` counts in `20270118131700_mls_group_commit_sequence.sql`: `supersedes_seq` appears **12**
times. **3** of them are inside the log reader (`:291`, `:337`, `:341`) and all three are
**projections** — the column is selected and returned to the client. **0** of the 12 is a
predicate. The reader hands the client the pointer and lets it decide.

## What this box would need

1. A way for the reader to mark a row superseded. Either a `superseded_by_seq` column maintained at
   insert, or a `not exists (select 1 from events e2 where e2.supersedes_seq = e.commit_seq)`
   predicate in the reader.
2. The client refusing a Welcome whose row is marked superseded, **before** decoding it.
3. A test that a superseded row's Welcome does not initialize a leaf.

All three are SQL and Kotlin. None needs the native exports `P04-021` is blocked on — the native
`join_group` signature already takes a hash, and the fix is entirely in what the caller passes.

## What must not be recorded

- **Not** "the Welcome is bound to the commit hash." It is bound to *a* hash, supplied by the same
  caller as the bytes. That is integrity, not authority.
- **Not** "the supersede path is covered." `P04-064` measured that **0** production sites ever set
  `supersedes_seq`; this box measures that the reader ignores it.
- **Not** "RFC 9750 §5.2.3 is satisfied." The section asks that a member joining from a Welcome be
  bound to the exact commit; a self-consistent hash is not that binding.

## Layer status

| layer | state |
|---|---|
| SQL source | read and measured |
| Kotlin source | read and measured |
| Rust source | read and measured |
| Postgres | **not run** — no database in this environment |
| Kotlin/Rust build | **not run** |
| device | not exercised |

Nothing on this page was executed. The figures are source measurements.

## Related

- `P04-064` — the supersede *authority*; this box is its read side.
- `P04-014` — the commit `sequence` the reader orders by.
- `P04-028` — Welcome delivery tracking by leaf, which is the acknowledgement half.
