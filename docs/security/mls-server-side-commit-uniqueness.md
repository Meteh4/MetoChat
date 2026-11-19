# P04-029 — server-side uniqueness for group/epoch/commit identity

**Box:** `P04-029 [IMPL]` — *"Add server-side uniqueness for group/epoch/commit identity."*
**Acceptance:** *"conflicting commit bytes cannot overwrite an accepted commit."*
**Verdict:** the acceptance **holds**, and it holds three times over — by a surviving unique key, by a
`for update` guarded comparison that raises before any write, and by having no `UPDATE`/`DELETE`/`ON CONFLICT DO
UPDATE` path to the events table at all. The box's *demand* is not fully met in one respect, and that limit is the
interesting part of this page.

## 1. What the acceptance actually asks, and why it holds

The sentence names one property: an accepted commit, once stored, cannot be replaced by different bytes under a
conflicting identity. Three independent mechanisms make that true, and they fail in different ways, so all three
are measured rather than the strongest one.

| # | Mechanism | Where | What happens on conflict |
| --- | --- | --- | --- |
| 1 | `unique (conversation_id, group_id, commit_hash)` | `20261114143610_mls_group_lifecycle.sql:42` | the bare `INSERT` raises `23505` and the transaction aborts |
| 2 | read-then-compare under a row lock | `20270118131700_mls_group_commit_sequence.sql:171-193` | any field disagreement raises `EM019` **before** an insert is attempted |
| 3 | no mutation path | 3 `INSERT` sites, 0 `UPDATE`, 0 `DELETE`, 0 `ON CONFLICT … DO UPDATE` | there is no code that could overwrite a row |

Mechanism 1 alone would be enough for the acceptance, and it is the one that survives a future refactor of the
RPC. Mechanism 2 is what makes a *replay* return the original receipt instead of erroring. Mechanism 3 is the
weakest of the three as evidence — it says what the tree does not contain today — but it is the reason the other
two are never bypassed.

## 2. The measured figures

Re-derived from the migration tree on every gate run, never copied:

| Figure | Value |
| --- | --- |
| migrations mentioning `mls_group_commit_events` | **11** |
| surviving `UNIQUE` keys on the events table | **2** — `(conversation_id, group_id, commit_hash)` and `(conversation_id, group_id, commit_seq)` |
| dropped `UNIQUE` keys | **1** — `(conversation_id, group_id, epoch)`, dropped at `20270118131700_mls_group_commit_sequence.sql:40` |
| `INSERT` sites into the events table | **3**, none carrying an `ON CONFLICT` clause |
| `UPDATE` statements against the events table | **1**, a one-time `commit_seq` backfill at `20270118131700_mls_group_commit_sequence.sql:22-26` — **0** runtime paths |
| `DELETE` statements against the events table | **0** |
| `ON CONFLICT … DO UPDATE` clauses on the events table | **0** across **3** `INSERT` sites |
| `EM019` conflict refusals | **1** raise site, inside the locked comparison |
| RLS policies or client `INSERT` grants on the events table | **0** grants; RLS is enabled at `20261114143610_mls_group_lifecycle.sql:48` |

## 3. The limit the demand does not cover

The box's demand lists three identities — *group*, *epoch*, *commit* — and the tree is now unique on two of them.
`(conversation_id, group_id, epoch)` was the third, and `P04-014` **dropped it deliberately**: a group can now
hold more than one candidate commit claiming the same prior epoch, which is exactly what a supersede path needs
(P04-064). The DS assigns `commit_seq` and records `claimed_prior_epoch` as the sender's untrusted claim, so
epoch is no longer an identity the server enforces.

This is the right trade for P04-014 and it does not weaken the acceptance — the acceptance is about *overwriting*,
and overwriting is blocked by hash plus immutability regardless of how many epochs coexist. But it means a plain
reading of the demand ("uniqueness for group/epoch/commit") is **not** satisfied: epoch uniqueness is gone by
design, replaced by sequence uniqueness. A reader who checks only the demand would ask for the constraint back and
re-break the supersede path.

## 4. What this page does not claim

- **No live catalog read.** These figures come from the migration files. The status of the deployed project
  `wflcfgmqwymgqnuuxwqc` was not queried in this measurement, so a migration that failed to apply would not show
  up here. A `select`-only read of `pg_constraint` would close that gap; it was not run.
- **No runtime test.** No conflicting `INSERT` was attempted against a live database, so the `23505` and `EM019`
  behaviours are read from source, not observed. `probe`: not run.
- **No Kotlin/Rust run.** The client's handling of `EM019` is `P04-021`'s subject, not this one.

## 5. Why the box stays open, and what closes it

The acceptance holds. The box stays `[ ]` because the demand's three-part identity list is only two parts
implemented, and the third is a deliberate retirement rather than an omission. Closing it means one of two
recorded decisions, not a code change:

1. **Amend the demand** to say *group/commit-identity/sequence* rather than *group/epoch/commit*, which is what
   the design now is, or
2. **Keep epoch uniqueness** and move the supersede path's multiple-candidate support somewhere else, which
   re-opens P04-014's deadlock.

The gate refuses the tick while the dropped-epoch-constraint count is `1` and the demand text still names epoch.

Evidence page for the constraint history and the sequence design: `docs/security/mls-group-commit-sequence-and-prior-epoch-ordering.md`.
Gate: `tools/verify-mls-server-side-commit-uniqueness.py`; mutation suite
`tools/test_verify_mls_server_side_commit_uniqueness.py`.
