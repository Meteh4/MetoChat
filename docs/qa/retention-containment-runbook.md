# Retention containment — owner deployment runbook

> **HISTORICAL PROCEDURE — DO NOT EXECUTE.** As of the owner's 2026-11-09
> production-only decision, the isolated-environment-first procedure below is
> superseded. P00-096 records the owner's attestation that the guard was already
> deployed to production; the claims below that nothing was deployed and that
> production deployment is still pending describe an earlier point in time.
> The `supabase link`, `supabase db push`, `retention_run()` invocation, scheduler
> and rollback instructions below are not current instructions. Do not repeat
> them or change production based on this historical document. Production-specific
> procedures must be reviewed and handed off separately; each destructive or
> hard-to-reverse operation needs its own explicit owner approval. Source files and
> historical observations do not establish the current live state. See the current
> roadmap §1.4 and `docs/qa/e2ee-owner-handoff.md` for status and next steps.


- **Roadmap tasks:** P00-029 and P00-037 (owner decisions, decided 2026-11-08); execution remains P00-030/031/033/034/036/038/039
- **Status:** Decision recorded and procedure prepared. **Nothing has been deployed.** The agent has not connected to, migrated, or altered any Supabase environment.
- **Owner decision:** pause the unsafe path **and** deploy the validated containment to production.

## 1. What is actually unsafe

The legacy `retention_run()` inferred Storage "orphans" from a **partial** reference set (`message_attachments`, `sticker_pack_items`) and then issued a **direct SQL `DELETE` against `storage.objects`**. Sealed message media and conversation group photos are not fully covered by that predicate, so the sweep can classify live, referenced objects as orphans. Direct SQL deletion is also not the supported physical Storage lifecycle path.

The reviewed containment file is `supabase/migrations/20270118120300_retention_storage_safety_guard.sql`. It:

- keeps tombstone TTL cleanup;
- keeps per-user hidden markers for the lifetime of their messages;
- **removes the Storage orphan sweep entirely** from the function body;
- forces `retention_storage_orphan_cleanup_enabled = 'false'` and adds a closed `retention_storage_reference_model_verified = 'false'` gate;
- deletes, queues, and reconciles **no** physical Storage object.

The client gate (P00-035) already makes `RunRetentionJobUseCase` return `retention_containment_active` without calling the RPC.

## 2. Decision rationale — why deploy the guard rather than unschedule the job

The owner chose to pause the unsafe path and deploy. There are two ways to "pause", and they are not equivalent:

| Option | Effect | Assessment |
| --- | --- | --- |
| Unschedule `retention-daily` | Stops the destructive sweep **and** stops tombstone TTL cleanup | Rejected as the primary mechanism: tombstones and expired rows accumulate indefinitely, which is its own privacy and growth problem, and it leaves the unsafe function definition live for any other caller. |
| **Deploy the containment function** | Destructive sweep no longer exists in the definition; safe cleanup continues | **Chosen.** Containment is in the code path itself, so it holds for cron, RPC, and any future grant — not just for one scheduler entry. |

So the pause is achieved **by deploying the guard**, not by disabling the scheduler. `retention-daily` (03:00 UTC, defined in `20261108120000_retention_job.sql`) may keep running, because what it calls is now contained.

If the owner additionally wants the scheduler quiet during validation, `cron.unschedule('retention-daily')` is reversible — but it must be re-scheduled afterwards, and it is **not** a substitute for deploying the guard.

**Accepted trade-off:** with the sweep contained, unreferenced Storage objects accumulate until P06 delivers the registry-backed Storage API lifecycle. That is deliberate: accumulating ciphertext is recoverable; deleting live media is not.

## 3. Prerequisites — do not skip

1. **Isolated test environment first.** P00-033/P00-034 must pass in a non-production Supabase project before P00-038 touches production. Do not point this at the live project to "save a step".
2. **Migration ledger check.** The local tree has 77 migrations ending at `20270118120300`. Confirm the target's applied head before pushing, so the deploy contains **only** the reviewed containment and not an unnoticed backlog.
3. **Synthetic data only** for the preservation check (sealed media + a group photo).
4. Evidence recorded per `manual-evidence-workflow.md`.

## 4. Procedure

Run from the repository root, in three steps: **0.** confirm what is already applied and compare against the
local tree; **1.** review the exact file that will be applied; **2.** link and apply.

> **Target changed 2026-11-10.** This procedure says "the **test** project"; there is no second project any
> more — `jvgmwgzewzoruiesfqdn` returns `404 Resource has been removed` and the only project is
> `wflcfgmqwymgqnuuxwqc`, which the owner designated as both target and dev because the app is unreleased and
> its data is expendable. The guard is in fact **already applied** there (ledger head `20270118120300`), so
> step 2 is a no-op today and this section is kept for a re-deploy or a fresh project.

The block contains **no comments on purpose**: interactive zsh treats a pasted `#` as an argument, not a
comment, so the command aborts (see AUDIT-080).

```bash
supabase migration list --linked
git log --oneline -1 -- supabase/migrations/20270118120300_retention_storage_safety_guard.sql
sha256sum supabase/migrations/20270118120300_retention_storage_safety_guard.sql
supabase link --project-ref wflcfgmqwymgqnuuxwqc
supabase db push
```

Then verify in the SQL editor of that environment:

```sql
-- Both flags must be false.
select key, value from public.retention_config
where key in ('retention_storage_orphan_cleanup_enabled',
              'retention_storage_reference_model_verified');

-- The function must contain no DELETE against storage.objects.
select pg_get_functiondef('public.retention_run()'::regproc);

-- Authenticated must NOT be able to execute it.
select has_function_privilege('authenticated', 'public.retention_run()', 'EXECUTE');
```

**Expected:** both flags `false`; no `storage.objects` deletion in the body; `has_function_privilege` returns `false`.

3. **P00-034** — create synthetic sealed media and a group photo, invoke `select public.retention_run();` as owner, and confirm both remain readable and downloadable, and that the result reports `storage_cleanup_contained: true` with `storage_orphans_deleted: 0`.
4. **P00-036** — open the retention admin UI and confirm the guarded action reports the disabled state without deleting anything.
5. **P00-038** — only after the above pass, repeat against the production project ref and record the live migration version.
6. **P00-039** — repeat the preservation check in the production-like environment.

## 5. Rollback posture

The containment is **additive and fail-closed**: it removes a destructive capability. There is no data-restoring rollback, because it deletes nothing. If the function must be reverted for an unrelated reason, reverting **reintroduces** the destructive sweep — so a rollback must not restore the pre-containment definition without re-disabling `retention-daily` first.

## 6. What remains open

P06 still owns the real fix: a registry-backed queue, Storage API deletion with per-object confirmation, and reconciliation. The closed `retention_storage_reference_model_verified` flag is **not** permission to re-enable the old direct-SQL path. Storage growth from contained orphans is a known, accepted exposure until then.

## 7. Boundary

This runbook is preparation. It does not deploy, does not check any OWNER box, and does not assert that any step above has been performed. Every execution step remains an owner manual task with recorded evidence.
