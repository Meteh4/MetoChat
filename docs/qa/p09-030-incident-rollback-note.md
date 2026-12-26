# P09-030 — incident and rollback note: key compromise, bad migration, Storage deletion failure, push leakage

Owner: Counter platform. The owner runs every command in this note; nothing here was executed for it.
Enforced by `python3 tools/verify-incident-rollback-note.py`.

This is the page you open *during* one of four incidents. It is deliberately not a runbook replacement: the long
procedures stay in the files it links. What this note owns is the ordering rule the four share — **capture before
you contain**, because containment changes the state that explains the incident — and one limit no incident
suspends: **a delivered copy cannot be recalled.**

Two things this note will not do. It will not tell you to delete a row that records what happened: no step here
empties `supabase_migrations.schema_migrations`, a conversation table, or either evidence ledger, and the rollback
judgement for schema state lives in [`p09-013-rollback-limits.md`](p09-013-rollback-limits.md). And it will not tell
you that a remote copy is now gone: a notification handed to FCM or APNs, a byte the platform already served, a
preview a worker fetched — those are outside this database's reach, and a sentence saying otherwise would be a
false comfort at the exact moment someone is deciding what to promise a user.

### Key compromise

**First step (read-only):** capture the device's view of the key before touching anything —
`select * from mls_device_key_history where user_id = '<account>' order by created_at;` and
`select * from mls_device_revocation_audit order by created_at desc limit 50;`. Both are append-only, so the rows
you are reading cannot be edited by the person you are investigating; `docs/security/revocation-latency.md` is the boundary document for the
question the ticket always asks — *how long does the thing that device already holds still work?* — and it answers
with live auth-config values and their date rather than with an assertion.

**Containment:** `revoke_mls_device()` retires the device's current key and appends the audit row; `revoke_device_session()`
and `revoke_other_device_sessions()` end the GoTrue sessions behind the compromised client, and
`unregister_device_token()` stops that device being addressed by push at all. `publish_device_key()` is the honest
follow-up for the *owner's* own device: republish so peers ratchet forward. Nothing here deletes the sealed history:
[`../security/e2ee-threat-model.md`](../security/e2ee-threat-model.md) is explicit that rotation does not unread
what was already delivered — and no client-side action can recall a copy already on a peer's disk.

**Rollback decision:** none. A revoke is not undone by re-running a migration; the retirement is the record.

### Bad migration

**First step (read-only):** `select version, name from supabase_migrations.schema_migrations order by version desc limit 15;`
next to `ls supabase/migrations | tail -15`, *before* deciding anything. The pair answers the only question that
matters at this point — applied-but-unexpected, or expected-but-unapplied — and both answers are perishable, since a
repair overwrites the first one.

**Containment:** stop the next `db push` from compounding it, then classify. `select` the objects the file created
and compare with the file; if a function body is the suspect, read the definition that wins the chain rather than
the one the first file wrote. `docs/qa/retention-containment-runbook.md` is the procedure for the case where the
migration *widened* what a worker can reach; `docs/qa/production-retention-preservation-procedure.md` is the one
for where retention is what moved.

**Rollback decision:** taken from [`p09-013-rollback-limits.md`](p09-013-rollback-limits.md), not from instinct —
it lists which change classes have an undo at all (of 119 redefinitions in the expansion window, 97 have no earlier
body in the repository to restore, so "replay the previous migration" is not an available action for those, and the
only thing that can be done is to fix forward or restore the project from a snapshot). A `drop table` in an incident
is not a rollback; it is a second incident with better lighting. If the correct action is `supabase migration
repair`, that is the owner's call with the reason written into the roadmap, not a `delete` issued at the ledger.

### Storage deletion failure

**First step (read-only):** `select * from storage_deletion_journal order by created_at desc limit 50;` and
`attachment_deletion_dry_run_report()` / `attachment_orphan_candidate_inventory()` /
`catalog_deletion_trigger_status()`. The journal is the statement of what the database *believes* it asked for; the
dry-run report is the statement of what the bucket actually holds. The gap between them is the incident.

**Containment:** `mark_attachment_deletion_candidates()` re-offers what is eligible;
`recover_stuck_attachment_deletions()` releases rows whose lease expired; `requeue_quarantined_attachment_deletion()`
returns a dead-lettered row to the queue with its attempt history intact. `record_storage_object_deletion()` is the
journal writer and stays a worker action, not something an operator calls to make a symptom stop. What makes the
failure safe is that the retry path is **bounded and terminal**: `20270118122600` re-offers a row only after
`next_deletion_attempt_at`, counts attempts, and at the limit dead-letters it to `quarantined` with
`deletion_dead_lettered_at` — a stuck row stays visible, immobile and terminal instead of looping (the table of
states is `supabase/README.md` §Storage lifecycle, and the incident that produced it is
[`../security/incident-storage-erasure-failure.md`](../security/incident-storage-erasure-failure.md)).

**Rollback decision:** none — the queue is forward-only. And the limit is the one the incident itself taught: a
physical object already handed to the storage backend for removal may still exist in a snapshot or a provider-side
copy, so a "deleted" row is a claim about our catalogue, not a guarantee about every copy. The user-facing wording
rule in `docs/security/product-claims-policy.md` §6 applies while the incident is open, not only after it closes.

### Push leakage

**First step (read-only):** `select id, device_token, session_id, created_at from device_tokens where user_id = '<account>' order by created_at;`
and the last dispatches in `net._http_response`. This is the only moment where "which token, which session, which
payload" is still answerable in one place.

**Containment:** `unregister_device_token()` removes the registration for a token the platform no longer trusts;
`revoke_device_session()` ends the session whose refresh token would mint new access tokens; the shared secret in
Vault (`notification_push_secret`) is rotated by the owner in the dashboard, which stops the *database* path even
for a caller holding a valid service key. Where each of these values lives is in `supabase/README.md` §5.1, which is also
the file that says the Vault *name* exists once — rotate by updating the secret's value, not by adding a second
row with the same name.

**Rollback decision:** none, and this is the scenario where the limit is the whole story. **A notification already
delivered to a device cannot be recalled**, cannot be deleted from the notification shade, and cannot be un-rendered
by revoking the token that carried it — the payload was in the request. The same applies to a lock-screen preview a
user enabled themselves: it lives in the OS's notification database, which is not ours. What containment can do is
stop the *next* one; any incident note, ticket or user-facing message that says the delivered copies were removed
is making the promise this box exists to forbid. If the leaked payload was a content preview, `docs/adr/0080-generic-push-and-preview-boundary.md` §5 is the
sentence to quote: generic payloads hide **content**, not **metadata** — Apple/Google and the operator can still
observe that a push happened, when, and roughly how big it was. And `docs/security/revocation-latency.md` puts the
recall limit in one line: *"Retirement stops the next read; it does not recall a write that was already handed to
the transport."*

## Actions this note offers, and where each is defined

<!-- generated by tools/verify-incident-rollback-note.py --emit-table; do not hand-edit -->
| action named in this note | defined by | still the live definition |
|---|---|---|
| `revoke_mls_device()` | `20270118131400_mls_revocation_audit.sql` | yes |
| `revoke_device_session()` | `20270118131500_push_registration_session_binding.sql` | yes |
| `revoke_other_device_sessions()` | `20270118131500_push_registration_session_binding.sql` | yes |
| `unregister_device_token()` | `20270118131500_push_registration_session_binding.sql` | yes |
| `publish_device_key()` | `20261113120000_e2ee_key_exchange.sql` | yes |
| `attachment_deletion_dry_run_report()` | `20270118121700_attachment_deletion_dry_run_report.sql` | yes |
| `attachment_orphan_candidate_inventory()` | `20270118122000_attachment_orphan_candidate_inventory.sql` | yes |
| `catalog_deletion_trigger_status()` | `20270118123000_catalog_removal_physical_state.sql` | yes |
| `mark_attachment_deletion_candidates()` | `20270118121500_retention_mark_deletion_candidates.sql` | yes |
| `recover_stuck_attachment_deletions()` | `20270118122600_attachment_deletion_retry.sql` | yes |
| `requeue_quarantined_attachment_deletion()` | `20270118122600_attachment_deletion_retry.sql` | yes |
| `record_storage_object_deletion()` | `20270118120400_storage_deletion_journal.sql` | yes |
<!-- end generated table -->

`--report` re-prints this derivation. The rule behind the table is unforgiving on purpose: if a step in an incident
note names a function no migration defines, the operator waits for a capability that does not exist, or runs the
name against the wrong object. Anything that is not in this table is not an action this note offers.

## Evidence you capture once, before anything else

```sql
-- read-only capture; run in the SQL editor of the affected project, in this order
select version, name from supabase_migrations.schema_migrations order by version desc limit 15;
select id, user_id, lifecycle, retired_at from mls_devices where user_id = :account order by created_at;
select * from mls_device_key_history where user_id = :account order by created_at;
select * from mls_device_revocation_audit order by created_at desc limit 50;
select id, device_token, session_id, created_at from device_tokens where user_id = :account order by created_at;
select status_code, content from net._http_response order by created desc limit 25;
select * from storage_deletion_journal order by created_at desc limit 50;
```

The block is SELECT-only as a rule, not a preference: an `update` or `delete` issued while the incident is open
destroys the state you were asked to preserve, and every one of these tables is either an append-only ledger or a
queue whose next state is decided by the row you would have changed.

## Limits of this note

Nothing was executed against a project to write it: the SQL above is offered as the operator's read, and this
document can prove only that the functions named exist in the migration chain. It says nothing about what a client
does after an incident, and **no build, no device test and no Gradle result underlies** any line in it — the
"what the user still sees on their screen" half of every scenario above is the owner's observation, not a
measurement recorded here. The kill switch that would make `push leakage` and `key compromise` one command instead
of four does not exist yet: `P09-009` and `P09-005` are open, and this note describes the actions available today
rather than the ones those boxes would add.
