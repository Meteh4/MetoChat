# INC-001 — Live retention sweep is deleting referenced E2EE media

> **Historical incident (ADR 0087, 2026-12-27).** This incident occurred under the removed E2EE design, whose media never registered attachment rows. The plaintext-era attachment registry (ADR 0070, `2027011812xx` migrations) is the replacement mechanism; whether the 72 lost objects' bytes survived remains Unknown (see `product-claims-policy.md` §6c). The facts and containment below are the record as written.



> **Method correction, 2026-11-09:** References below to the project S3-compatible listing or S3
> diff as an independent/authoritative physical-backend inventory are superseded. Upstream Storage
> source routes S3 listing through a database listing; the deployed version is not established.
> The old P00-092 procedure must not be run or used to infer physical erasure or recoverability.
> A documented independent method is needed; until then physical status remains Unknown. See the
> STOP notice in `docs/qa/storage-orphan-reconciliation-runbook.md`.

**Status:** Historical data loss confirmed; **containment now live and verified** (see §6). Recovery of the 72 still Unknown.
**Finding:** MC-001. **Requirements:** SR-18, SR-20. **Tasks:** P00-028…P00-039, P00-086…P00-091, P06.
**Observation clock:** `2026-11-09 11:17:56 UTC` (database `now()`, not the analyst's local date).
**Containment verified:** `2026-11-09 11:40 UTC` — owner-applied; agent re-read only.
**Method:** read-only SQL through the owner-connected Supabase connector. **No write, DDL, deploy, or scheduler change was performed.**

---

## 1. Why this incident exists

The roadmap previously carried MC-001 as *code-confirmed, live impact unverified*. That is no longer
accurate. The destructive definition is live, it has run repeatedly, and it has already deleted
objects that live rows still reference. This note records the observations so the containment
decision under P00-037 can be re-sequenced against evidence rather than assumption.

Everything in §2 was returned by the live database. Everything in §3 is read from this repository.
§4 separates what is **not** known. No section below authorises a production change.

## 2. Observed live facts

Project `your-project-ref` (`ap-northeast-2`, `ACTIVE_HEALTHY`, PostgreSQL 17.11.0.002).

### 2.1 The containment migration is not deployed

| Fact | Observed value |
| --- | --- |
| Applied migration head | `20270118120200_encrypted_message_replies` |
| Applied migration count | 76 |
| Local migration count | 77 |
| Missing migration | `20270118120300_retention_storage_safety_guard` |

Corroborating: `retention_config_key_check` still permits only two keys
(`retention_tombstone_ttl_days`, `retention_storage_orphan_cleanup_enabled`). The guard adds a third
(`retention_storage_reference_model_verified`). Its absence confirms the guard was never applied.

### 2.2 The destructive definition is live

`public.retention_run()` — zero arguments, `RETURNS jsonb`, `SECURITY DEFINER`, `SET search_path = ''`.

| Fact | Observed value |
| --- | --- |
| `md5(pg_get_functiondef(...))` | `31178a6117b6aaeab07ecff0c0f9ebd7` |
| Definition length | 3935 characters |
| Body contains `storage.objects` | **true** |

The live body executes `delete from storage.objects` where `bucket_id = 'chat-media'` and the object
name matches **none** of:

- `message_attachments.storage_path`
- `message_attachments.thumbnail_path`
- `sticker_pack_items.storage_path`

### 2.3 The scheduler is armed

| `jobid` | `jobname` | `schedule` | `command` | `active` |
| --- | --- | --- | --- | --- |
| 3 | `retention-daily` | `0 3 * * *` | `SELECT public.retention_run();` | **true** |

`retention_storage_orphan_cleanup_enabled` = **`'true'`** (set 2026-10-24 22:25 UTC).
`retention_tombstone_ttl_days` = `30`.

### 2.4 It has already fired — 72 objects

`retention_run_log` holds **16 rows**, every one `status = 'completed'`, none with an error.
`sum(storage_orphans_deleted)` = **72**. Non-zero runs:

| `started_at` (UTC) | `storage_orphans_deleted` |
| --- | --- |
| 2026-11-09 03:00 | 2 |
| 2026-11-08 03:00 | 2 |
| 2026-11-07 03:00 | 15 |
| 2026-11-06 03:00 | 33 |
| 2026-11-01 03:00 | 10 |
| 2026-10-31 03:00 | 3 |
| 2026-10-25 03:00 | 7 |

`tombstones_deleted` and `hidden_deleted` are 0 in every row. The sweep is the only part doing work.

### 2.5 The reference set protects nothing

| Table | Row count |
| --- | --- |
| `public.message_attachments` | **0** |
| `public.sticker_pack_items` | 19 |

With `message_attachments` empty, two of the three protected predicates can never match.

### 2.6 A referenced group photo is already gone

| Fact | Observed value |
| --- | --- |
| `conversations.group_photo_path IS NOT NULL` | 1 |
| …whose object is missing from `storage.objects` | **1** |

The row still points at an object that no longer exists. This is reference loss, not orphan cleanup.

### 2.7 Three live messages are queued for the next run

`storage.objects` in `chat-media` currently holds **3 objects**, all uploaded 2026-11-09 06:53–06:55 UTC.
Each has **0** matches in all three protected predicates. Each maps to a live message:

| Object suffix | `messages.kind` | `is_encrypted` | `deleted_at` |
| --- | --- | --- | --- |
| `…/0.png` | `image` | true | **null** |
| `…/0.m4a` | `audio` | true | **null** |
| `…/0.m4a` | `audio` | true | **null** |

These are not orphans. They are undeleted, encrypted, user-visible messages whose media the next
scheduled run will delete.

**Next scheduled run: `2026-11-10 03:00 UTC`** — roughly 15h40m after the observation clock.

**Addendum — re-read 2026-11-09 15:20 UTC (P00-115).** The table above is a dated observation, not a
standing expectation. `chat-media` now holds **10** objects. Partitioning on the containment timestamp
shows the original **3** pre-brake objects still present at **895,720 bytes**, byte-identical to this
baseline, plus **7** uploaded after containment. All 10 map to a live, undeleted message. The increase
is ordinary usage, not a regression. `docs/qa/storage-orphan-reconciliation-runbook.md` §5 was corrected
from a fixed three-row expectation to this predicate so later uploads cannot produce a false failure.

## 3. Mechanism (read from this repository)

Two independent gaps make the predicate structurally wrong, not merely stale.

**E2EE media never registers an attachment row.** `send_encrypted_message`
(`supabase/migrations/20261111120000_e2ee_messaging.sql:127`) inserts into `public.messages` only.
It never writes `message_attachments`; attachment paths travel inside the sealed ciphertext, which
the server cannot read by design. Every E2EE media object therefore looks unreferenced to the sweep.
This is why `message_attachments` is empty while encrypted media exists. **The zero-knowledge design
and this predicate are fundamentally incompatible** — widening the predicate cannot fix it, because
the server is not permitted to know the references.

**Group photos are referenced from a table the predicate never consults.**
`OfflineFirstGroupRepository.uploadGroupPhoto` (`core/data/.../group/OfflineFirstGroupRepository.kt:237`)
uploads to `chat-media` at `<conversation_id>/<user_id>/<photo_id>/group-photo.jpg` and records the
path via `remote.setGroupPhoto` into `conversations.group_photo_path` — never into
`message_attachments`. §2.6 is the observed consequence.

This is exactly the reasoning already written into the unapplied guard's header comment. The live
evidence confirms it.

## 4. What is NOT known

- **Whether the 72 deletions are recoverable.** Still Unknown, but no longer speculative. Supabase's
  own documentation states that a SQL delete from `storage.objects` **does not remove the object from
  the bucket** — it orphans it. The bytes therefore plausibly survive; what is unknown is whether
  Supabase's orphan scanner has since removed them. The authoritative check is an S3-protocol listing
  diffed against the catalog: `docs/qa/storage-orphan-reconciliation-runbook.md` (P00-092), feeding
  P00-089. **PITR is the wrong tool** — it restores catalog rows, not bytes, and here the bytes are the
  part that plausibly survived. See `docs/security/incident-storage-erasure-failure.md` (INC-002) for
  the same anti-pattern's opposite consequence: erasure paths that do not actually erase.
- **Which objects the 72 were.** The log stores counts only, no paths. Unrecoverable from the log.
- **Whether backups or PITR cover the window.** Plan-dependent, not inspected.
- **Whether affected users can still see local copies.** Device-side, not inspected.
- **Whether any other bucket is affected.** Only `chat-media` was examined; the live predicate is
  scoped to that bucket.

## 5. Containment options

The guard in `20270118120300_retention_storage_safety_guard.sql` removes the sweep entirely and
preserves tombstone TTL cleanup. It remains the correct durable fix and is already reviewed.

There is also a **narrower emergency brake**: the live function reads
`retention_storage_orphan_cleanup_enabled` on every invocation and skips the entire `storage.objects`
block when it is not `'true'`. Setting that existing row to `'false'` is a single-row `UPDATE` — no
DDL, no deploy, no scheduler change, reversible — and it stops the next run while leaving tombstone
cleanup intact.

| Option | Effect | Cost |
| --- | --- | --- |
| **A — config brake now** | Stops the sweep before the next run | One-row UPDATE; guard still owed |
| **B — deploy guard to production now** | Durable containment | Skips the P00-033/034 test-env gate the owner set |
| **C — keep the approved sequence** | Test env first, then production | Next run fires first; §2.7 media is lost |

Option C was approved when MC-001's live impact was unverified. §2 changes that premise.

**Decision — P00-086, owner, 2026-11-09: Option A.** Set
`retention_storage_orphan_cleanup_enabled = 'false'` before the 2026-11-10 03:00 UTC run. No DDL, no
migration deploy, no scheduler change; reversible. **P00-033/P00-034 are retained, not waived** — the
durable guard still owes the test-environment gate before production.

Residual exposure of Option A: this is configuration, not a code fix. The unsafe definition stays
callable, and flipping that key back to `'true'` re-arms the sweep. Only deploying the P00-032 guard
removes the `storage.objects` statement, and only P06 replaces it with a safe lifecycle.

**The agent executed nothing.** Applying the brake (P00-087) and verifying the next run (P00-088) are
owner actions. The exact statements are in `docs/qa/e2ee-owner-handoff.md`.

## 6. Containment verification — 2026-11-09 11:40 UTC

The owner applied containment between the two observations. The agent only re-read. Observed:

| Check | Result |
| --- | --- |
| Applied migration head | **`20270118120300_retention_storage_safety_guard`** — now in the ledger |
| `retention_run` definition md5 | `9e8fee2800075a171e38d80ace4bed1c` (was `31178a6117b6aaeab07ecff0c0f9ebd7`) |
| Definition length | 2351 chars (was 3935) |
| Executable `DELETE FROM storage.objects` | **absent** (regex-tested, not substring) |
| `allow_delete_query` bypass | **absent** |
| `storage_cleanup_contained` marker | **present** |
| `retention_storage_orphan_cleanup_enabled` | `false` |
| `retention_storage_reference_model_verified` | `false` (closed, as designed) |
| Three live media objects (§2.7) | **all present**, each with exactly 1 live message reference |

The guard is live, the ledger matches the local tree at 77 migrations, and the media that was queued
for deletion survived. Tombstone TTL cleanup is preserved.

**Containment is verified by definition, not yet by execution (P00-115, re-read 15:20 UTC).** The
newest `retention_run_log` row is still `2026-11-09 03:00:00 UTC` — it ran *before* containment at
11:40, and no scheduled run has happened since. Totals are unchanged at **16 runs / 72 orphans
deleted**, and `retention_run` still hashes to `9e8fee2800075a171e38d80ace4bed1c` (2351 chars). So the
surviving media is evidence the guard removed the DELETE, **not** evidence that a scheduled run has
been observed to skip it. The first real test is the `2026-11-10 03:00 UTC` run, which is exactly
**P00-088**; it stays open until that row exists and reads `storage_orphans_deleted = 0`.

**A false positive worth recording.** The naive test `definition ilike '%storage.objects%'` still
returns `true` on the contained function, because the guard carries the comment *"No storage.objects
DELETE is executed here."* The inventory runbook originally presented that substring test as its
headline signal; it has been corrected to a regex over the executable statement plus the containment
marker. A substring match on a body that contains comments is not a safety test.

**Deviation from the recorded decision.** P00-086 selected Option A and explicitly *retained* the
P00-033/P00-034 test-environment gate. What was applied is the durable guard, deployed directly to
the only project — i.e. production first, with no isolated test environment. The outcome is better
than Option A, but the gate was not honoured as recorded. **Ratified by the owner 2026-11-09 under
P00-096:** applied via `supabase db push`, production the first and only target, deviation **accepted**
because the app is not publicly released. That rationale limits the user-facing blast radius; it does
not retroactively satisfy P00-033/P00-034, whose purpose was to avoid an unvalidated destructive change
against the only copy of real data. Those boxes stay open, and **P00-055** (isolated environment) was
raised in priority so the next change does not repeat the deviation. P00-087/P00-088 remain unchecked,
because connector reads are not owner manual acceptance.

**Still open:** the 72 prior deletions are not undone by containment, and INC-002 is untouched —
`delete_account`, `reconcile_user_data_export_jobs`, and `purge_expired_link_previews` still carry
executable direct-SQL deletes and still bypass `storage.protect_delete`.

## 7. Boundary

These are agent-observed connector reads, **not owner manual acceptance**. P00-021…P00-027 remain
unchecked OWNER tasks; the owner must ratify these observations before P00-028 can close. This note
implies no production change, no passed test, and no deployment. Recovery is not claimed.
