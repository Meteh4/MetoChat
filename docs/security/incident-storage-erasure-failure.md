# INC-002 — Erasure paths delete catalog rows but leave physical bytes

> **Historical incident (ADR 0087, 2026-12-27).** Catalog-row deletion without physical erasure is a Storage-lifecycle property, not an encryption one, so the mechanism described below is not removed by the plaintext switch. Its listed functions were later given registry/journal-backed successors (`2027011812xx` migrations); whether physical erasure is now complete must be re-verified live and is not claimed closed by this record.



> **Method correction, 2026-11-09:** References below to the project S3-compatible listing or S3
> diff as an independent/authoritative physical-backend inventory are superseded. Upstream Storage
> source routes S3 listing through a database listing; the deployed version is not established.
> The old P00-092 procedure must not be run or used to infer physical erasure or recoverability.
> A documented independent method is needed; until then physical status remains Unknown. See the
> STOP notice in `docs/qa/storage-orphan-reconciliation-runbook.md`.

**Status:** Confirmed by live inspection + primary vendor documentation. **Retention contained 2026-11-09; the three erasure paths remain unsafe.**
**Finding:** MC-001. **Requirements:** SR-20, SR-21. **Tasks:** P00-092…P00-095, P06-022…P06-042.
**Related:** `docs/security/incident-retention-storage-loss.md` (INC-001) — same root anti-pattern, opposite consequence.
**Observation clock:** `2026-11-09 11:32 UTC` (database `now()`).
**Method:** read-only SQL through the owner-connected Supabase connector, plus repository reading. **No write, DDL, deploy, or scheduler change.**

---

## 1. Summary

INC-001 established that the retention sweep deletes catalog rows for **live** media. Investigating
whether those deletions are recoverable surfaced a second, independent defect that runs in the
opposite direction:

> Supabase's own documentation states that deleting rows from `storage.objects` with SQL **does not
> remove the object from the bucket** — it leaves the physical file **orphaned**.

So the same statement that destroys the user's *access* to a file does **not** destroy the file.
Every erasure path built on it is therefore not an erasure path.

- **INC-001 consequence:** users lose access to media they still own. Bytes probably survive.
- **INC-002 consequence:** users who deleted their accounts were told their data was erased, while
  the bytes plausibly remain in the storage backend, unreachable but retained.

## 2. Primary source

Supabase Docs, *Delete objects* (updated 2026-05-29), verbatim:

> "Deleting objects should always be done via the **Storage API** and NOT via a **SQL query**.
> Deleting objects via a SQL query will not remove the object from the bucket and will result in
> the object being orphaned."

<https://supabase.com/docs/guides/storage/management/delete-objects>

Corroborated by Supabase's troubleshooting guidance, which lists direct SQL deletion from
`storage.objects` as the cause of orphaned objects that "continue to consume storage space".

## 3. The vendor guardrail exists — and this code overrides it

The live database has a statement-level trigger:

```
CREATE TRIGGER protect_objects_delete BEFORE DELETE ON storage.objects
  FOR EACH STATEMENT EXECUTE FUNCTION storage.protect_delete();
```

Live `storage.protect_delete()` body:

```sql
IF COALESCE(current_setting('storage.allow_delete_query', true), 'false') != 'true' THEN
    RAISE EXCEPTION 'Direct deletion from storage tables is not allowed. Use the Storage API instead.'
        USING HINT = 'This prevents accidental data loss from orphaned objects.',
              ERRCODE = '42501';
END IF;
```

The guardrail's own hint names this exact failure. Every affected function defeats it with:

```sql
perform set_config('storage.allow_delete_query', 'true', true);
```

This is not an undocumented side effect. The repository comment at
`supabase/migrations/20261030120000_account_deletion.sql:432` explicitly names `storage.protect_delete`
and disables it. **The protection was knowingly bypassed.**

## 4. Live blast radius — four found, three still unsafe

Read from `pg_proc` on `your-project-ref`; every row below returned `true` for both columns.

| Live function | Direct SQL delete | Bypasses guard | Purpose |
| --- | --- | --- | --- |
| `delete_account(p_email text, p_code text)` | yes | yes | **Account erasure** |
| `reconcile_user_data_export_jobs(p_user_id uuid)` | yes | yes | **DSAR export cleanup** |
| `purge_expired_link_previews(p_batch_limit integer)` | yes | yes | Link-preview purge |
| `retention_run()` | **no — fixed 2026-11-09 11:40 UTC** | **no** | Retention sweep (INC-001); contained by the P00-032 guard |

**Update, 2026-11-09 11:40 UTC:** the owner deployed the retention guard, so `retention_run` no longer
carries an executable delete and no longer bypasses the trigger. **Three of the four remain unsafe** —
the erasure paths were not touched. Re-reading confirmed `delete_account`,
`reconcile_user_data_export_jobs`, and `purge_expired_link_previews` all still return
`has_direct_sql_delete = true` and `bypasses_guard = true`.

Two other functions reference `storage.objects` but do not delete from it
(`set_group_photo`, `verified_chat_media`) and are not implicated.

Repository anchors for the same pattern:

| Migration | Line |
| --- | --- |
| `20261030120000_account_deletion.sql` | 433, 435, 443, 451 |
| `20261031120000_dsar_data_export.sql` | 225, 226, 583, 585, 593 |
| `20261106120100_link_preview_hardening.sql` | 78, 79 |
| `20261108120000_retention_job.sql` | 163, 165 |
| `20261129120000_preserve_message_hidden.sql` | 81, 83 |
| `20270118120000_restore_qr_e2ee.sql` | 277, 279, 287 |

`delete_account` sweeps `avatars`, `sticker-library`, `dsar-exports`, and `chat-media`;
`purge_expired_link_previews` sweeps `link-previews`. All five buckets are potentially affected.

### 4a. Static regression gate (P00-103, added 2026-11-09)

`tools/verify-storage-erasure.py` reproduces the table above **from the migration history alone**, with
no database access — an independent cross-check of the `pg_proc` reading. It scans 148 functions across
78 migrations and returns exactly the three unsafe functions, resolving `retention_run` to the
containment migration with zero deletes and zero bypasses.

Two properties are deliberate:

- **Latest-definition-wins.** Migrations are immutable and replay in order, so the six anchor files
  above yield only three live offenders; the other definitions are superseded history. Flagging every
  historical occurrence would make the gate permanently red and therefore useless.
- **Comments are stripped.** `20261011120000_message_actions.sql` contains the phrase
  *"SQL must not delete from storage.objects directly"* — correct guidance that a naive substring gate
  would report as a violation.

It is a **ratchet, not a pass**. The three functions are baselined against the tasks that must retire
them (`delete_account` → P06-036, `reconcile_user_data_export_jobs` → P06-038,
`purge_expired_link_previews` → P06-061). It fails on a new offender, on a baselined function growing,
and on a stale entry that should have been tightened. Verified end-to-end: injecting a new unsafe
function and growing a baselined one each exit non-zero.

**A green run does not mean erasure works.** It means the known-broken surface did not get worse.
INC-002 stays open until P06 replaces these paths with the Storage API lifecycle.

### 4b. The non-SQL surface — audited clean, now prohibited (P00-104, 2026-11-09)

SQL is not the only way to reach this bug. PostgREST exposes `storage.objects` as a table, so
`postgrest.from("objects").delete { }` in Kotlin or `rest.delete("objects", …)` in an Edge Function
orphans bytes identically — and §4a's migration-only gate would never have seen it.

Every deletion call site was audited:

| Surface | Call sites | Mechanism | Verdict |
| --- | --- | --- | --- |
| Kotlin chat media | `SupabaseMediaRemoteDataSource:81` | `BucketApi.delete` | Storage API — correct |
| Kotlin avatars | `SupabaseUserRemoteDataSource:76` | `BucketApi.delete` | Storage API — correct |
| Kotlin sticker backup | `SupabaseStickerLibraryBackupRemoteDataSource:53` | `BucketApi.delete` | Storage API — correct |
| Edge `send-push` | `index.ts:447,504` | PostgREST delete on `device_tokens` | Unrelated table |
| Edge `unfurl-link` | `index.ts:1856` | In-memory `Map.delete` | Not a backend call |

No `postgrest.from("objects")`, `postgrest["objects"]`, `schema("storage")`, or `/rest/v1/objects`
access exists in any production source. Because the audited baseline is **zero**, the gate now
**prohibits** catalog access outright rather than baselining it, and reports file and line. Test
sources are exempt so a regression test may name the forbidden pattern.

This closes the *regression* hole, not INC-002: the three SQL functions in §4 are still unsafe.

**Tooling defect worth recording.** While extending the gate, a generator script wrote `\b` into the
regex as a literal backspace (`0x08`). The branch was silently dead and the source looked correct on
screen; only a deliberate match probe exposed it. A test now asserts the compiled pattern contains no
control characters. The lesson generalises to every generated regex in this repository.

## 5. Why this matters beyond quota

For an E2EE messenger this is a **right-to-erasure** problem, not a billing annoyance:

- A user who invoked account deletion received a success result. The catalog rows are gone, so the
  data is unreachable through the app — but unreachable is not erased.
- DSAR export cleanup has the same shape.
- Any product claim of the form "we delete your data when you delete your account" is **not
  substantiated** while these definitions are live. Under `docs/security/product-claims-policy.md`
  §2 a claim must match technical reality; §5 already bans recipient-erasure overclaiming. This adds
  a concrete, verified gap on the *server* side.

Ciphertext at rest limits the confidentiality impact — the retained bytes are encrypted — but it
does not satisfy an erasure obligation, and metadata (path, size, timestamps, owner) is not encrypted.

## 6. Recovery implication for INC-001

Because SQL deletion orphans rather than destroys, the 72 objects counted in `retention_run_log`
**may still exist as bytes** in the storage backend. They are unreachable through the Storage API
because their catalog rows are gone. This makes P00-089 a concrete, answerable question rather than
a speculative one, answered by the P00-092 inventory.

The vendor-supported way to establish the truth is to diff the S3-protocol listing against the
catalog. Supabase exposes an S3-compatible endpoint at
`https://<project-ref>.supabase.co/storage/v1/s3`. Procedure in
`docs/qa/storage-orphan-reconciliation-runbook.md` (P00-092).

**Do not assume recovery.** Whether the bytes survive depends on whether Supabase's orphan scanner
has since removed them. That is Unknown until the listing is run.

Note also: PITR is the wrong tool here. Restoring the database would restore catalog rows, not
bytes — and in this incident the bytes are the part that plausibly survived. The S3 listing is the
authoritative check.

## 6a. Interim containment proposed — not deployed

The erasure defect itself is P06 work. But there is a **second, ongoing loss** that P06 cannot
retroactively repair: deleting the catalog row destroys the authoritative record of the object's
exact name, size, version, and owner. Some paths are partly reconstructible while referencing rows
survive, but `delete_account` deletes those rows too — after which nothing in SQL can enumerate the
orphaned bytes or attribute them to anyone. Every account deletion between now and the P06 cutover
permanently widens that blind spot.

`supabase/migrations/20270118120400_storage_deletion_journal.sql` (P00-098) proposes an interim
journal: an operator-only, RLS-enabled table plus an AFTER DELETE row trigger on `storage.objects`
that records identity before the row disappears. It deletes nothing, restores nothing, and advances
no `physical_state`; only the future P06 worker may do that.

**It is UNVALIDATED and NOT deployed.** No local PostgreSQL was available, so the file has never been
parsed or executed. Both trade-offs were **accepted** under **P00-097** on 2026-11-09 (owner delegation,
ADR 0081 Accepted). They remain worth restating because they bound what deployment enables:

- **Fail-closed:** a journal insert failure aborts the delete. Because the trigger is row-level on
  `storage.objects`, a journal outage blocks **every** Storage deletion, not only account deletion.
  The alternative — swallowing the error — silently produces unindexable orphans.
- **Platform-owned table:** the trigger sits on `storage.objects`, owned by `supabase_storage_admin`.
  A Storage upgrade may drop it silently, so **P00-101** makes the post-upgrade re-check mandatory.

Review and deployment procedure: `docs/qa/storage-deletion-journal-runbook.md`. Alternatives, rejected
options, and the two trade-offs are recorded in **ADR 0081** (Proposed). Notably, simply leaving catalog
rows in place was rejected on a verified fact: `avatars` and `link-previews` are **public** buckets, so
retaining their rows after account deletion would keep the objects publicly reachable — trading a
retention problem for an access-control problem. This does **not** make account deletion an erasure;
SR-21 remains unmet until P06.

## 7. What is NOT known

- Whether the physical bytes for the 72 INC-001 deletions still exist. **Unknown** — P00-092.
- How many accounts have been deleted while `delete_account` had this definition, and therefore how
  many users are affected by the erasure gap. **Not inspected.**
- Whether Supabase's orphan scanner has run against this project, and on what schedule. **Unknown.**
- Actual orphaned byte volume. `storage.buckets_analytics` is empty on this project, so physical
  usage cannot be measured from SQL; it requires the dashboard Storage report or the S3 listing.

## 8. Boundary

Agent-observed connector reads and vendor documentation, **not owner manual acceptance**. No OWNER
box is checked from this note. Nothing was written, deployed, or reconciled. The durable fix is
already scoped in P06 (registry-backed queue + Storage API deletion worker); this note records that
the defect is **live and wider than retention**, and that erasure claims are affected now.
