# P00-B live backend inventory — owner runbook

- **Roadmap tasks:** P00-021 … P00-027 (owner manual inspection). Unblocks P00-028, which in turn unblocks **M00**.
- **Status:** Procedure prepared. **No inspection has been performed.** The agent has not read, queried, or changed any live Supabase environment for this runbook.
- **Why this exists:** P00-B is the current critical path. Every remaining P00 item except P00-028 is an owner action, and P01 is gated on M00. These are **read-only** queries; they change nothing.
- **Evidence:** record results per `manual-evidence-workflow.md` using `EV-<date>-P00-0xx-<env>` identifiers.

## 0. Safety and scope

Run these in the **Supabase SQL editor** (or `psql`) as the project owner. Every statement below is `SELECT`-only or a CLI read. Nothing here writes, deletes, deploys, or unschedules.

Use **counts, hashes, and definitions** — never dump user rows. Where a query could return content, it is written to return metadata only. Redact project refs to an environment alias (`prod`, `staging`) in filed evidence.

## 1. P00-021 — migration ledger

```bash
supabase migration list --linked
```

Record the applied head and the export time. The local tree has **77** migrations ending at `20270118120300_retention_storage_safety_guard.sql`. Anything applied live but absent locally, or local but not applied, is **drift** — record it, do not fix it here.

Repository filenames are not deployment proof; this ledger is.

## 2. P00-022a…e — live function definitions

One query returns all five subjects at once. Hash the body so it can be compared to a repository revision without filing the whole definition:

```sql
select p.proname,
       md5(pg_get_functiondef(p.oid)) as definition_md5,
       length(pg_get_functiondef(p.oid)) as body_len
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and p.proname in (
    'retention_run',                    -- P00-022a
    'delete_account',                   -- P00-022b
    'publish_device_key',               -- P00-022c
    'get_peer_device_key',              -- P00-022c
    'save_key_backup',                  -- P00-022c
    'publish_group_key_deliveries',     -- P00-022d
    'get_group_key_deliveries',         -- P00-022d
    'get_group_key_snapshot',           -- P00-022d
    'enforce_group_message_encryption', -- P00-022e
    'enforce_message_security_on_update'-- P00-022e
  )
order by p.proname;
```

**A missing row is a finding**, not an empty result — it means the function was never deployed under that name.

For the retention function specifically, test whether an **executable** destructive statement is
present. Use this three-column form:

```sql
select pg_get_functiondef(p.oid) ~* 'delete[[:space:]]+from[[:space:]]+storage\.objects'
         as has_direct_sql_delete,
       pg_get_functiondef(p.oid) ilike '%allow_delete_query%'      as bypasses_storage_guard,
       pg_get_functiondef(p.oid) ilike '%storage_cleanup_contained%' as has_containment_marker
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public' and p.proname = 'retention_run';
```

| `has_direct_sql_delete` | `bypasses_storage_guard` | `has_containment_marker` | Verdict |
| --- | --- | --- | --- |
| false | false | true | **Contained** — the P00-032 guard is live |
| true | true | false | **Unsafe** — pre-containment definition is live |
| anything else | | | Unexpected drift — record the full definition |

> **Correction, 2026-11-09.** An earlier revision of this runbook used
> `ilike '%storage.objects%'` as the headline test and called it the single most important fact.
> **That test is unreliable and must not be used.** The containment guard deliberately contains the
> comment *"No storage.objects DELETE is executed here"*, so a plain substring match returns `true`
> on a **correctly contained** function. Match the executable statement with the regex above instead.
>
> The earlier revision also used `'public.retention_run()'::regproc`, which fails with
> `42883 function ... does not exist`: `regproc` takes a bare name, not an argument list. Use
> `'public.retention_run'::regproc`, `'public.retention_run()'::regprocedure`, or the `pg_proc` join
> shown above.

To compare against a revision, dump the definition and diff it locally:

```sql
select pg_get_functiondef('public.retention_run'::regproc);
```

The same three-column test applies to the other functions that touch Storage. As of the 2026-11-09
observation, `delete_account`, `reconcile_user_data_export_jobs`, and `purge_expired_link_previews`
still return `true / true / false` — see `docs/security/incident-storage-erasure-failure.md`.

## 3. P00-023a / P00-023b — scheduler and recent runs

```sql
-- P00-023a: is the job scheduled, enabled, and what does it call?
select jobid, jobname, schedule, command, active
from cron.job
where jobname = 'retention-daily';
```

Expected from `20261108120000_retention_job.sql`: `0 3 * * *`, `SELECT public.retention_run();`. **No row** means pg_cron was absent or the job was never created — record that, because it changes the exposure window.

```sql
-- P00-023b: recent outcomes, metadata only.
select started_at, finished_at, status,
       tombstones_deleted, hidden_deleted, storage_orphans_deleted,
       left(coalesce(error_message, ''), 200) as error_excerpt
from public.retention_run_log
order by started_at desc
limit 20;
```

**`storage_orphans_deleted > 0` on any past run is evidence that the destructive sweep already executed.** Record the count and timestamp; do not attempt to infer which objects were lost from this table alone.

## 4. P00-026a…d — deployed Edge Function identity

```bash
supabase functions list --project-ref <project-ref>
```

Record each function's **version and updated timestamp** separately from the Git commit — a deployed version is not implied by a source file. The repository defines three: `send-push`, `unfurl-link`, `export-user-data`.

| Task | Function |
| --- | --- |
| P00-026a | `send-push` |
| P00-026b | `unfurl-link` |
| P00-026c | account-related (Auth is managed; record any custom function or state none) |
| P00-026d | `export-user-data` |

If the CLI does not expose a hash, record the version number and update time and mark the hash **Unknown**. Do not substitute the local file's hash for the deployed one.

## 5. P00-024 / P00-025 — Storage behaviour and references

**Non-production only, synthetic objects only.**

- **P00-024:** upload a synthetic object, delete it through the **Storage API**, and record whether the row and the physical object both disappear and whether versioning retains a copy. Do not test by deleting from `storage.objects` directly — that is the unsafe path being contained.
- **P00-025:** in a synthetic conversation, send a sealed image and set a group photo, then record which reference rows exist for each. Reference tables to inspect: `message_attachments`, `sticker_packs`, `sticker_pack_items`, and the conversation's group-photo path column.

The point of P00-025 is to demonstrate concretely that the legacy orphan predicate's reference set is **incomplete** — that is the defect the containment guards against.

## 6. P00-027 — client compatibility baseline

Record which **actual installed builds and accounts** can currently write legacy direct ciphertext and legacy group ciphertext. Use real version numbers, not "the current app". This becomes the cutover baseline for P09.

## 7. What to report back

For each task: evidence ID, the observed value, and `PASS` / `FAIL` / `BLOCKED`. Where a fact could not be established, report **Unknown** explicitly — P00-028 requires unknowns to stay unknown rather than be filled with assumptions.

The three highest-value facts, if time is short:

1. `live_body_mentions_storage_objects` (§2) — is the destructive definition live?
2. Any `storage_orphans_deleted > 0` in the run log (§3) — has it already fired?
3. The applied migration head (§1) — what is actually deployed?

Those three determine whether the containment approved under P00-037 is urgent or merely prudent.

**Answered 2026-11-09 (observation clock, read-only connector):** all three were read directly and the answer is **urgent**. The guard is unapplied (head `20270118120200`), the live body does contain `storage.objects`, and the run log shows **72 deletions across 16 completed runs**. Full evidence, mechanism, and unknowns: `docs/security/incident-retention-storage-loss.md`. The remaining queries in this runbook are still worth running for P00-022b…e, P00-026a…d, and P00-027, which were not covered by that incident investigation. **Superseded in part by §7a (P00-111):** P00-022b…e, P00-026a…d and P00-021 have since been read and filed for ratification; P00-027 still requires client builds. The head cited above (`20270118120200`) is the pre-guard state as observed then — the guard is now applied, head `20270118120300`; see INC-001 §6. **The OWNER boxes stay unchecked**: agent-observed connector reads are not owner manual acceptance.

## 7a. Agent-observed values, ready for owner ratification (P00-111, 2026-11-09)

**Observed 2026-11-09 13:42 UTC** (sandbox observation clock; the connector returns no server
timestamp of its own). Read through the owner-connected Supabase connector against `wflcfgmqwymgqnuuxwqc`
(PostgreSQL 17.11), **read-only**. These were previously observed but never filed in any document,
which meant P00-022b…e and P00-026a…d had to be started from scratch. They are recorded here so the
owner can **verify and ratify** rather than re-derive.

**Ratified by the owner 2026-11-09.** The owner accepted the values in this section as recorded, which
lifts the P00-028 blocker **for these values only**. P00-021, P00-022a–e, P00-023a/b and P00-026a–d were
already checked before this ratification; **P00-024, P00-025 and P00-027 are not covered by it** and stay
open with no evidence, so any note built on this section must keep those facts Unknown. The original
banner read: *these are not owner acceptance; every OWNER box stays unchecked* — superseded for this
section, kept here so the earlier state is not lost. Re-run the §2/§4 queries and compare before relying
on a hash later: a changed `definition_md5` means the definition moved since the 2026-11-09 13:42 UTC
observation.

### P00-022a…e — live function definitions

| Task | Function | `definition_md5` | `body_len` |
| --- | --- | --- | --- |
| P00-022a | `retention_run` | `9e8fee2800075a171e38d80ace4bed1c` | 2351 |
| P00-022b | `delete_account` | `223a509fd1d8653260c7f0217a37eeab` | 8132 |
| P00-022c | `publish_device_key` | `a0c9a5e2924d80c708ac6c287d3e0f07` | 1327 |
| P00-022c | `get_peer_device_key` | `c3111b5b95bd4eaa67943e72b304a75d` | 991 |
| P00-022c | `save_key_backup` | `7add138d9576461c408546840eb46e4b` | 1187 |
| P00-022d | `publish_group_key_deliveries` | `f1bd4bbd585a354dcf08254bc8704ba7` | 4603 |
| P00-022d | `get_group_key_deliveries` | `da71358ed345617f37522691b5c239af` | 706 |
| P00-022d | `get_group_key_snapshot` | `4c57992dc3caf717b812aa12627498f2` | 740 |
| P00-022e | `enforce_group_message_encryption` | `00010e5be2a0d4e792a4426e90f35f4a` | 1065 |
| P00-022e | `enforce_message_security_on_update` | `49e7f0795be0cee7bd530ca7ac8deb03` | 6535 |

**All 10 rows returned** — no function is missing, which §2 notes would itself be a finding.
`retention_run`'s hash matches the contained definition recorded in INC-001 §6, an independent
confirmation that the guard is still live and unmodified.

**Matching to a repository revision is still the owner's step.** A hash proves *identity*, not
*provenance*: the owner must confirm which migration produced it, or record drift. `delete_account`
is expected to match `20270118120000_restore_qr_e2ee.sql`, the latest definition in the local history.

### P00-026a…d — deployed Edge Function identity

| Task | Function | Version | Status | `verify_jwt` | Updated (UTC) |
| --- | --- | --- | --- | --- | --- |
| P00-026a | `send-push` | **28** | ACTIVE | false | 2026-11-05 19:41:56 |
| P00-026b | `unfurl-link` | **14** | ACTIVE | false | 2026-10-23 10:37:28 |
| P00-026c | *no custom account function* | — | — | — | — |
| P00-026d | `export-user-data` | **13** | ACTIVE | false | 2026-10-22 21:32:33 |

`send-push` exposes `ezbr_sha256`
`bda91c783d9b5c9516a7bd466238ddfdb5de56ff2ee933b81e8daad4dc8750fa`. The other two return **no hash
field**, so their content hash is **Unknown** — the version number is recorded instead, as §4 requires.
The local file's hash was not substituted.

**P00-026c:** only three functions are deployed and none is account-related; Auth is Supabase-managed.
The owner should record "none deployed" rather than leaving it Unknown.

**`verify_jwt = false` on all three is by design, not a finding.** Each validates a caller in source:
`send-push` requires `x-metochat-push-secret` (`index.ts:76`); `unfurl-link` and `export-user-data`
accept that shared secret **or** an `Authorization: Bearer` JWT and return 401 otherwise
(`index.ts:1679–1691` and `:72–83`). This matches ADR 0013 and the trust-boundary matrix. Recorded so
the owner does not have to re-derive the justification.

### P00-021 — migration ledger

**77 migrations applied; head `20270118120300` (`retention_storage_safety_guard`).** The local tree had
78 files when this was read; the only unapplied one was `20270118120400_storage_deletion_journal.sql` —
consistent with the journal being written but never deployed (P00-099/P00-100 still open).

**Update, later the same day:** the tree now has **82** files and **five** unapplied ones, because P06-002
added `20270118120500_attachment_object_registry.sql` (additive `public.attachment_objects`), P06-003 added
`20270118120600_attachment_object_references.sql` (additive `public.attachment_object_references`, created
**empty**), P06-009 added `20270118120700_attachment_reference_capture.sql` (capture primitives, a
deferred commit-time guard and a reference-cleanup trigger on `message_attachments`, plus a gate table
seeded **closed**), and P06-004 added `20270118120800_attachment_registry_backfill.sql` (two additive
`physical_state` / `physical_checked_at` columns on `attachment_objects`, a batched backfill function
covering **message attachments only** that deliberately does not call itself, and a read-only status
function). All four were written under the owner's narrow P06 implementation exception and none has ever
been executed anywhere; **no backfill has ever been run**, so the registry stays empty. The **production
ledger above is unchanged** — still 77 applied, head `20270118120300` — because no unapplied file was
deployed. Stage A of `docs/qa/isolated-test-environment-runbook.md` now expects 82 present and holds all
five files out of the dry run so it still ends at production's head (AUDIT-073, AUDIT-074, AUDIT-075,
AUDIT-076).

The four P06 files are **order-dependent**: P06-003's `on delete restrict` foreign key references the table
P06-002 creates, P06-009's functions and triggers reference both, and P06-004 **alters** P06-002's table
while **inserting into** P06-003's, so applying a subset fails on unresolved relations. A syntax parse
cannot detect that; see `docs/qa/sql-static-parse-check.md` §5.

The full ordered ledger was returned by the connector. Filing it verbatim is the owner's P00-021 step,
because that task requires export into the **private** evidence register, which never enters this
repository (ADR 0074 / P00-064).

### Still not established by these reads

P00-023a/b (scheduler and run log) were verified earlier under INC-001 but are not re-read here;
P00-024, P00-025 and P00-027 need synthetic objects and client builds and cannot be answered by a
connector query at all. **No production write, DDL, or deployment was performed.**

## 7b. Comparison trap — raw definition hashes are environment-specific

Recorded 2026-11-09 while verifying the new dev environment (P00-055). The `definition_md5` values in §7a
are **production's raw `pg_get_functiondef` output**. Comparing them byte-for-byte against a project
freshly built from the same migrations reports **15 differences out of 150** — every one of them false:

- **13** differ only by comments and whitespace (production stores those bodies minified),
- **2** differ only by whitespace,
- and `rls_auto_enable` is **Supabase's own** function, which varies with the platform patch level.

After stripping comments and whitespace, **all 149 application functions match exactly**. So for
P00-022a…e provenance matching, either compare against **production only**, or normalise comments and
whitespace on both sides first. A raw-hash mismatch against a rebuilt environment is **not** evidence of
drift. The comment-stripping cause is Unknown; the logic equivalence is verified.

## 8. Boundary

This runbook performs nothing. It does not check any OWNER box, and it does not authorise a production change. P00-028 may be written only from the evidence the owner supplies here.
