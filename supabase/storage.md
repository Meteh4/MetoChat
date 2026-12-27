# Storage, retention and erasure

Delete-for-me retention limits and the registry/journal storage lifecycle.
Moved verbatim from the former `supabase/README.md` §4 (2026-12-27 split).

## Delete-for-me retention

Apply migrations in order with the Supabase CLI, but review the pending migration list before
`supabase db push`: it may include other future-dated features in this repository. The
`20261108120000_retention_job.sql` migration originally expired per-user hidden markers after
90 days; `20261129120000_preserve_message_hidden.sql` replaces that behavior without rewriting
migration history. A hidden marker now remains while
its message exists; deleting the message or account cascades the marker. The deprecated
`retention_hidden_ttl_days` setting is removed, while the legacy `hidden_deleted` response/log
field remains zero for new runs. The scheduled job still cleans tombstones and orphaned media.
The migration adds a `message_id` index for cascading deletions; measure its build/lock time on a
production-sized staging copy before deployment. Do not roll back to the old expiry function: a
subsequent run could reveal still-existing messages again.

Before rollout, an authorized database operator should inspect the historical audit trail:

```sql
select count(*) filter (where hidden_deleted > 0) as runs_with_expired_markers,
       coalesce(sum(hidden_deleted), 0) as expired_markers
from public.retention_run_log;
```

A positive count means previous jobs erased some delete-for-me markers; it does **not** identify
affected users or allow those markers to be reconstructed. Coordinate any historical impact
review with privacy and product owners. The isolated PostgreSQL fixture and its limits are in
[`tools/retention-tests`](../tools/retention-tests/README.md).


## Storage lifecycle: registry, references, and erasure (P06-042)

Deleting a row from `storage.objects` in SQL does **not** remove the physical object — it orphans it,
and that orphan is the incident behind `storage_deletion_journal`. Erasing bytes is therefore not a
database operation at all: it is a Supabase Storage API call made by a server-only process. Everything
below exists to keep that one fact from being lost.

#### The model: three tables and one rule

| Table | What it holds | Why it is separate |
| --- | --- | --- |
| `attachment_objects` | One row per **physical object identity**: bucket, path, content type, size, `lifecycle_state`, `physical_state`, attempt bookkeeping. | It must outlive every referencing row. A missing `message_attachments` row is not evidence that bytes are gone, and the registry is what makes that distinction possible. |
| `attachment_object_references` | One row per **(object, holder, subject)**: `reference_class` says who references it, `reference_id` carries the polymorphic subject key (`<message_id>/<position>`, `<conversation_id>`, `<user_id>`, …). | An object may be referenced by several holders; erasure has to wait for all of them. |
| `storage_deletion_journal` | One row per erasure attempt or confirmed absence. | The registry records an opinion about an object; the journal records that something happened. It is **append-only by trigger**: `UPDATE` and `DELETE` raise `MC026`. |

The rule that ties them together: **a reference is only a reference if its subject exists.** A
reference row pointing at a deleted message is not a lifecycle reference — it is a permanent lock,
because an object with a reference is never a deletion candidate and the trigger that removes
references only fires on a delete of a subject that is already gone. Check, do not assume:

```sql
select public.attachment_dangling_reference_report(null) -> 'summary';
-- {"references": 36, "healthy": 36, "dangling": 0, "known_classes": 36}
```

`dangling` must be **0**. Anything else is a repair, not a cleanup: `restore_message_attachment_rows(batch,
false)` rebuilds provable `message_attachments` rows (conventional path parsing only, geometry left
`NULL`, a poster frame restored as the video's `thumbnail_path` and never promoted to an attachment of
its own). Dry by default; `true` is the dry run.

#### Lifecycle states

| `lifecycle_state` | Meaning | Written by |
| --- | --- | --- |
| `reserved` | An upload slot was claimed and its window opened; no bytes are proven yet. | `reserve_upload_path` (window bounded by `upload_reservation_ttl`) |
| `uploaded` | The object exists and is referenced by a live holder. | `register_attachment_object`, `promote_reserved_upload` |
| `deletion_eligible` | Every reference is gone and the marking knob allowed it to be queued. | `mark_attachment_deletion_candidates`, the account/DSAR/link-preview queue transitions |
| `deletion_queued` | Claimed by the worker under a row lock; an erasure attempt is (or was) in flight. | `claim_queued_attachment_deletions` |
| `deleted_confirmed` | The Storage API returned 2xx. Tied by CHECK to a non-null `deletion_confirmed_at`. | `record_attachment_deletion_outcome` |
| `quarantined` | Terminal for every automatic path: retries exhausted (`deletion_dead_lettered_at`) or an object nobody can classify. | retry dead-lettering, reconciliation |
| `deletion_failed` | Allowed by the schema, written by **nothing** in this lifecycle. A row here came from outside it and should be investigated rather than trusted. | — |

Two fields are deliberately distinct from the state: `physical_state` (`unknown` / `present` /
`missing` / `failed`) is a claim about bytes and is repaired only by reconciliation against the
catalog; `deletion_confirmed_at` is a claim that the API said so. Nothing merges them, and no count in
a report is allowed to add them together.

#### Authority: who may do what

- **No client ever receives the `service_role` key** — the app uses the anon key and RLS, and the
  erasure path is unreachable from it. The only holders of the secret are the Edge Function runtime
  (injected by the platform) and server-side tooling.
- Catalog writes are server-only: registry registration, promotion, claiming and outcome recording are
  `security definer` functions with `search_path = ''`, `EXECUTE` revoked from `public`, `anon` and
  `authenticated`, and granted to `service_role` only.
- **There is no SQL-delete shortcut and none may be documented as one.** `delete from storage.objects`
  removes the metadata and leaves the bytes; `delete from attachment_objects` removes the only record
  an object has and is refused outright wherever bytes may exist (the reservation sweep refuses any row
  with a reference or with a catalog object). Both are catalog losses, not erasures.
- The journal is append-only by construction, so an erasure claim cannot be edited away after the fact.

#### Operator functions

| Function | Read or write | Use it when |
| --- | --- | --- |
| `attachment_dangling_reference_report(limit)` | read-only | after any change to capture triggers, and as the first step of every audit |
| `attachment_deletion_dry_run_report()` | read-only | before opening any knob; it counts what *would* be eligible |
| `attachment_orphan_candidate_inventory(limit)` | read-only | to see catalog objects that have no registry row at all — an inventory, explicitly **not** a deletion plan |
| `reconcile_registry_physical_state(batch, dry)` | write, dry by default | when `physical_state` is `unknown` on a row whose catalog object is absent |
| `restore_message_attachment_rows(batch, dry)` | write, dry by default | when the dangling report is non-zero for message classes |
| `sweep_expired_upload_reservations(limit)` | write | to retire expired reservations — never touches a row with a reference or with a catalog object |
| `attachment_deletion_candidates()` | read-only | the marking rule's own view, for review |
| `recover_stuck_attachment_deletions(batch, max_attempts, dry)` | write, dry by default | to re-offer `deletion_queued` rows whose backoff has passed, and dead-letter them at the limit |
| `requeue_quarantined_attachment_deletion(object_id, reason)` | write | to bring one dead-lettered object back by hand, with a recorded reason |

#### The worker

The erasing process is the Edge Function `delete-queued-attachments` plus three SQL functions in
`20270118121800_attachment_deletion_worker.sql`:

| Piece | What it does |
| --- | --- |
| `claim_queued_attachment_deletions(p_batch_limit)` | The **lease**: moves `attachment_objects` rows `deletion_eligible` → `deletion_queued` under a row lock and returns their identity (bucket, path, generation, size). Deletes nothing. |
| `record_attachment_deletion_outcome(p_object_id, p_outcome, p_http_status)` | The **per-object result**: `confirmed` completes the lifecycle to `deleted_confirmed`; `missing`/`failed` advance `physical_state` only. Raises on any other outcome string, so an unrecognised Storage response can never be recorded as success. |
| `dispatch_attachment_deletion_worker()` | Queues one pg_net POST to the function, reading the URL and shared secret from Vault so neither appears on a shell. |

**It ships DISABLED and stays disabled.** `retention_config` key
`retention_attachment_worker_enabled` is `'false'`, and every read is `is distinct from 'true'`, so a
missing row means closed too. Opening it is an owner decision requiring its own explicit approval
(ADR 0070 lists production enablement as open). Note that the worker only *consumes*
`deletion_eligible` rows, and only `retention_attachment_marking_enabled` produces those — that knob is
also closed.

**There is a schedule, and it is inert.** `20270118122400` registers one `pg_cron` job whose command
text carries the guard itself:

```sql
select case
         when (select value from public.retention_config
               where key = 'retention_attachment_worker_enabled') = 'true'
         then public.dispatch_attachment_deletion_worker()
       end;
```

With the knob closed the job runs, evaluates the guard and **never invokes the worker**: no pg_net
request, no Vault read, no warning. That is deliberate — the guard lives in the command so it stays
visible in `cron.job` to anyone auditing the schedule, and closing the knob takes effect without
touching cron.

**Retries are bounded and end somewhere.** `20270118122600` re-offers `deletion_queued` rows as
`deletion_eligible` only after `next_deletion_attempt_at` has passed, increments `deletion_attempts` on
each attempt, and at the limit dead-letters the row to `quarantined` with `deletion_dead_lettered_at`.
A stuck row is therefore visible, immobile and terminal rather than silently looping — and
`physical_state`, the attempt count and the next-attempt time all remain on the row.

Deploy in the repository's standing order — **migrations before functions**:

```bash
supabase db push --linked
supabase secrets set ATTACHMENT_DELETION_WORKER_SECRET="$(openssl rand -hex 32)"
supabase functions deploy delete-queued-attachments
```

For the SQL dispatch path to work, the same random value and the function URL must also exist in
Vault (a name exists once, so use `vault.create_secret` only the first time):

```sql
select vault.create_secret('https://<project-ref>.supabase.co/functions/v1/delete-queued-attachments', 'attachment_deletion_worker_url');
select vault.create_secret('<the same long random value>', 'attachment_deletion_worker_secret');
select name from vault.decrypted_secrets where name like 'attachment_deletion_worker%';
```

Without both, `dispatch_attachment_deletion_worker()` raises a warning and returns
`{"dispatched": false, "reason": "vault_secrets_missing"}` rather than failing the caller. Calling the
function directly with the secret header works without Vault, which is what the verification probe
does.

**Status of the evidence:** the classification rule is unit-tested locally with a fake fetch
(`supabase/functions/delete-queued-attachments/index_test.ts`, run with `deno test
supabase/functions`), and the live status codes for a missing object were observed by the P06-024 probe
against a throwaway fixture — not against user data. The code is written so a wrong guess stays safe:
only an explicit 2xx is ever treated as `confirmed`, and everything else means "not erased". The
isolated procedure is in
[`docs/qa.md#isolated-test-environment`](../docs/qa.md#isolated-test-environment).

