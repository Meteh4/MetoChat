# Registry consistency sweep — 2026-11-11

- **Why:** by the end of this day eleven functions had changed and every check had been about *one* box. Nothing had asked whether
  the tables still agree with each other.
- **Method:** `tools/registry-invariant-sweep.sql`, read-only, eleven checks, run live against `wflcfgmqwymgqnuuxwqc`. Thirteen
  registry objects were added and three deploys landed the same day, so a contradiction was plausible, not hypothetical.

## Results

| check | value | reading |
| --- | --- | --- |
| `total_objects` | 46 | avatars 4 (2 uploaded, 2 deleted_confirmed), chat-media 17 (13 uploaded, 2 eligible, 1 quarantined, 1 deleted_confirmed), dsar-exports 1, link-previews 4 (all deleted_confirmed), sticker-library 20 |
| `dangling_references` | **0** | no message points at an unregistered object |
| `dangling_thumbnails` | **0** | same for thumbnails |
| `uploaded_but_absent` | **5** | see below |
| `confirmed_but_present` | **0** | no confirmed deletion left bytes behind |
| `deletable_but_referenced` | **0** | the retention predicate's core promise holds |
| `expired_reservations` | **0** | no reservation backlog |
| `queued_backlog` | **0** | nothing stuck in the queue |
| `unregistered_storage_rows` | **0** | every chat-media and sticker object has a registry row |
| `policy_violation_positions` | **0** | album arity CHECK holds |
| `stale_export_references` | **1** | see below |

## The five absent rows, itemised

Four are **sticker tombstones**: `physical_state = 'missing'`, `is_deleted = true` on the pack item, no journal row (they predate
the trigger), and they will never be queued because the tombstone is permanent. That is the intended design recorded under P06-060,
not a defect.

The fifth is **new**, and it is not intentional: a `dsar_export` row, `lifecycle_state = 'uploaded'`,
`physical_state = 'missing'`, **zero objects in the `dsar-exports` bucket**, no journal row.

## What the fifth row turned out to be

Its export job is `status = 'expired'` with `expires_at = 2026-10-23`. The archive was removed by the old direct-SQL cleanup, which
recorded nothing — the exact failure P06-038 exists to replace. But the row was not merely stale:

- it still holds a reference row (`reference_class = 'dsar_export_job'`, `created_by_role = 'postgres'`, i.e. created by a backfill);
- `attachment_deletion_candidates()` requires *no reference*, so the row is **not a candidate**;
- `20270118122200` releases references only for jobs it expires **during its own run** (`newly_expired`), so a job that was already
  expired when it was deployed is in neither set.

Conclusion: the row can never move. It would report `uploaded` forever, and the metric that counts "rows claiming absent bytes"
would carry it as a permanent false positive — which matters, because that metric is one of the ways this project decides whether
erasure is honest.

**Fix written, not deployed:** `20270118123400_reconcile_stale_export_references.sql` — one idempotent pass that releases the
reference of every `expired`/`failed` export job through the same `drop_object_references` helper the deployed cleanup uses, and
does nothing else. No eligibility transition, no queue entry, no Storage call: once the row is unreferenced the existing candidate
predicate and queue decide the rest, so lifecycle state keeps a single writer.

Verified by `tools/retention-tests/stale-export-references.test.mjs`, 14 checks: two stale jobs released, the live `ready` job's
reference untouched, a second run a no-op, and the released archive becomes an ordinary candidate afterwards.

## What this sweep does not prove

It compares tables to each other and to `storage.objects`. It does not verify that any byte is intact, that a ciphertext decrypts,
or that a URL is still valid. Zero rows here means the *model* is consistent, never that the content is.
