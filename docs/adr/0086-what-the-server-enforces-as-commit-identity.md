# ADR 0086 — Which identities the server enforces for a commit

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** **Accepted** — option A, decided 2026-11-17.
- **Date:** 2026-11-17
- **Boxes affected:** P04-029 (closes on this decision, not on code); relates to P04-014
- **Evidence:** `docs/security/mls-server-side-commit-uniqueness.md`,
  `tools/verify-mls-server-side-commit-uniqueness.py` (8 figures, 23 mutation cases)

## The question

P04-029's demand names **three** identities:

> Add server-side uniqueness for **group/epoch/commit** identity. *Acceptance:* conflicting commit
> bytes cannot overwrite an accepted commit.

The acceptance **holds**, three independent ways:

1. a surviving `unique (conversation_id, group_id, commit_hash)` — `20261114143610_mls_group_lifecycle.sql:42`;
2. a read-then-compare under `for update` that raises `EM019` before any write —
   `20270118131700_mls_group_commit_sequence.sql:171-193`;
3. **0** mutation paths to the table at all: 3 `INSERT` sites, **0** carrying `ON CONFLICT`, **0**
   runtime `UPDATE` (the 1 `UPDATE` is the one-time `commit_seq` backfill at `:22-26`), **0** `DELETE`,
   **0** RLS grants.

But the tree is unique on **two** of the three identities, and the third is missing **on purpose**:

- `unique (conversation_id, group_id, epoch)` was **dropped deliberately** by P04-014
  (`20270118131700_mls_group_commit_sequence.sql:40`), so that more than one candidate can claim the
  same prior epoch — which is exactly what a supersede path needs.
- `commit_seq` uniqueness replaced it.

So *epoch is no longer an identity the server enforces*, and restoring it would re-open the deadlock
P04-014 removed. A literal reading of the demand is unsatisfied **by design rather than by omission**.

This is not a bug to fix. It is a demand that has fallen behind a decision.

## Options

### A — Amend the demand to `group/commit/sequence`

The box text becomes: *"Add server-side uniqueness for group/commit/sequence identity"*, matching what
the server enforces today. Nothing in the tree changes.

- **Costs:** a demand edit. It must record *why* epoch was dropped, or the next reader will "fix" it
  back — the drop is one `alter table` away from being reversed by someone reading only this box.
- **Buys:** the demand and the tree agree, and the supersede path keeps working. The box closes with
  no code and no risk.
- **Must be recorded with it:** the pointer at `:40` and P04-014's reason.

### B — Keep epoch uniqueness and move multiple-candidate support elsewhere

Restore `unique (conversation_id, group_id, epoch)` and carry the candidate set in a separate table or
column that is not the uniqueness key.

- **Costs:** P04-014's deadlock returns unless the separate structure avoids it entirely. That is new
  schema, new migration ordering, and a re-measurement of every gate that pins the current shape.
- **Buys:** the demand as written is satisfied, so no document has to change.
- **Risk:** this is the expensive option chosen to avoid editing a sentence. It should only be taken
  if multiple-candidate-at-one-epoch is itself in doubt — and P04-014's measurement says it is not.

## Recommendation

**A.** The third identity was dropped by an evidence-backed decision, and B re-opens that decision to
satisfy a document. Demands should follow decisions, not the reverse.

**If A is chosen**, the amendment must name the deadlock, not just the new wording — otherwise the box
becomes a trap for whoever reads it next.

## What stays true under either option

Conflicting commit bytes cannot overwrite an accepted commit: the `commit_hash` uniqueness, the
`EM019` compare under lock, and the absence of any mutation path all remain. The acceptance was never
the problem; the demand's noun list is.

## Decision

**Option A — taken 2026-11-17.** The demand is amended to *group/commit/sequence*, which is what the
server enforces. No schema change: B would restore `unique (conversation_id, group_id, epoch)` and
re-open the multiple-candidate deadlock P04-014 removed, to satisfy a sentence.

**Recorded with the amendment, as this ADR required:** epoch is not an enforced identity because
`20270118131700_mls_group_commit_sequence.sql:40` dropped `unique (conversation_id, group_id, epoch)`
so more than one candidate can claim the same prior epoch — which is what the supersede path
(`P04-064`…`P04-066`) needs. `commit_seq` uniqueness replaced it. Anyone reading the amended demand
must not "restore" the epoch constraint without re-opening P04-014.
