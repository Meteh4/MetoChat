-- =============================================================================================
-- Copyright MetoChat contributors.
-- P06-023 [IMPL]: Make retention mark deletion candidates transactionally without deleting
--                 Storage metadata directly.
-- Roadmap acceptance: "the queue contains only objects satisfying the documented
--                 unreferenced/expired state."
-- Design authority: docs/adr/0070-attachment-registry-and-storage-lifecycle.md, "Proposed lifecycle
--                 and concurrency" step 3 (mark eligible under a transaction and lock, only after all
--                 authoritative references are absent; claiming must prevent concurrent new
--                 references; unknown and incomplete fail closed) and step 4 (a server-only worker
--                 leases QUEUED work — not this file).
-- Depends on: 20270118121400 (P06-022 `attachment_deletion_candidates()`, deployed at ledger 88 and
--                 behaviourally proven by probe J / AUDIT-098), 20270118120500 (registry + lifecycle
--                 vocabulary + `attachment_objects_state_idx`), 20270118120600 (references, FK ON
--                 DELETE RESTRICT), 20270118120700/120900/121000 (the six capture classes, each of
--                 which refuses a deletable state at commit time), 20270118120300 (the live contained
--                 `retention_run()` this file replaces).
--
-- WHAT THIS FILE DOES (three things, all additive):
--   1. Adds ONE fail-closed config key, `retention_attachment_marking_enabled`, shipped as 'false',
--      by extending the existing `retention_config_key_check` allowed-key list from 3 keys to 4.
--   2. Creates `public.mark_attachment_deletion_candidates(p_batch_limit integer default 200)`,
--      which transitions registry rows from `uploaded` to `deletion_eligible` — and ONLY rows that
--      the P06-022 predicate returned AND that still satisfy every condition when re-checked under a
--      row lock. It marks nothing while the knob is closed.
--   3. Replaces `public.retention_run()` so that marking happens INSIDE the retention transaction
--      (the box's literal requirement: retention marks, transactionally), reporting the counts in its
--      jsonb result. Every other byte of retention behaviour is preserved: the tombstone TTL cleanup,
--      the absent Storage orphan sweep, the run-log write, the MC031 failure path and the owner-only
--      EXECUTE grant.
--
-- WHAT THIS FILE DOES *NOT* DO — each item is another box, and none may be inferred from this one:
--   * NO physical deletion, NO Storage API call, NO write to `storage.objects`, NO delete of any row
--     anywhere. `deletion_eligible` is a mark, not an erasure; a marked object's bytes are untouched
--     and it stays readable until a worker exists. Erasure is P06-024/P06-029.
--   * NO queue table, NO lease, NO claim token, NO worker and NO `deletion_queued` transition. ADR
--     0070 step 4 gives queued work to a server-only worker that leases it; with no worker and no
--     lease, writing `deletion_queued` here would publish work nothing can consume and would fake a
--     claim this file cannot enforce. Marking stops at `deletion_eligible`, which is the queue's
--     input set. That is P06-024/P06-029.
--   * NO grace period and NO expiry value. ADR 0070 step 3 requires "the grace/expiry policy permits
--     it", and that policy is an OPEN ADR 0070 decision ("no numerical retry, grace or expiry value").
--     It is also not derivable from this schema: `attachment_object_references` rows are DELETED by
--     `drop_object_references`, not tombstoned, so nothing records when the last reference went away
--     and no grace window can be computed from it. Inventing a number here would be exactly the
--     unapproved policy the ADR withholds, so this file implements the reference condition only and
--     leaves the unmet precondition documented and the knob closed.
--   * NO `object_generation` check. ADR 0070 step 3 also requires "the object generation still
--     matches", but `attachment_objects.object_generation` is nullable and its deployed Storage API
--     representation is explicitly unverified ("no worker may be enabled on a guessed format").
--     Matching an unverified column would be a guess, so generation is P06-024.
--   * NO `physical_state` consult and NO reconciliation of registry rows whose bytes are already
--     gone. That is P06-034; the predicate deliberately does not read `physical_state` either.
--   * NO new `retention_run_log` column. The run log keeps exactly its 7 columns
--     (id, started_at, finished_at, tombstones_deleted, hidden_deleted, storage_orphans_deleted,
--     status, error_message) and its status CHECK ('running','completed','failed'). Distinguishing
--     queued / physically deleted / failed in the run log is P06-033. Consequence, stated plainly so
--     it is not discovered later: pg_cron discards `retention_run()`'s jsonb return, so a scheduled
--     run would mark objects with NO persisted per-run record. That is precisely why the knob ships
--     closed and why it must not be opened before P06-033 lands.
--   * NO owner-visible dry-run report (P06-031), NO orphan inventory for the 13 unregistered
--     historical chat-media objects (P06-035 — the predicate cannot see them, so marking cannot
--     either), NO account-deletion or DSAR rewiring (P06-036/P06-038), NO group-photo replacement
--     routing (P06-039).
--   * It does NOT open the P00 safety guard: `retention_storage_reference_model_verified` stays
--     'false' and `retention_storage_orphan_cleanup_enabled` stays 'false'. It does not re-add the
--     removed direct-SQL sweep, does not satisfy SR-21, does not close INC-002, and does not move ADR
--     0070 off Proposed. M06 stays where it is; enablement is P06-030/P06-056/P06-058 territory.
--
-- WHY MARKING IS SAFE TO DEPLOY CLOSED, AND WHAT MAKES IT SAFE WHEN OPEN:
--   * Fail-closed knob. The value is read as `is distinct from 'true'`, so a missing row, a NULL, a
--     typo or an empty string all mean CLOSED. Only an explicit 'true' marks anything. `retention_run()`
--     is scheduled daily at 03:00 UTC by pg_cron (20261108120000 §5, and pg_cron IS installed on
--     wflcfgmqwymgqnuuxwqc), so this guard is what keeps the daily job inert.
--   * Lock-based claim, per ADR step 3. Each candidate row is re-read `FOR UPDATE` before it is
--     marked. `attachment_object_references.object_id` is a foreign key, so an INSERT of a reference
--     takes `FOR KEY SHARE` on the parent registry row, and `FOR KEY SHARE` conflicts with `FOR
--     UPDATE`: a concurrent reference attach blocks until the marking transaction ends, and a
--     reference that committed first is seen by the re-check and the object is skipped.
--   * The claim is also enforced by already-deployed code. All six capture classes refuse a deletable
--     state at commit time — `register_attachment_object` ("path is in a deletion or held state"),
--     the live message-attachment guard ("attachment guard: deletable_state"), the group-photo,
--     avatar, sticker, DSAR and link-preview captures ("deletable_state"), plus the reservation and
--     promotion primitives — 23 refusal sites across 20270118120700/120900/121000/121100/121200. So
--     a transaction that attaches a reference to an object this function has just marked cannot
--     commit its relational row: the capture trigger raises and the whole transaction, including the
--     reference, rolls back. This file therefore changes NO existing primitive to get that property.
--   * Re-check under the lock. The predicate is STABLE and was evaluated before the lock was taken,
--     so the state, the class and the reference absence are all re-verified at mark time, and the
--     UPDATE itself carries `and lifecycle_state = 'uploaded' and deletion_confirmed_at is null` so a
--     lost race updates zero rows instead of overwriting a winner.
--   * Bounded batch. At most `p_batch_limit` candidate rows are examined per call (1..5000, same
--     bounds as `sweep_expired_upload_reservations`), so one call cannot hold locks over the whole
--     registry.
--   * Constraints respected by construction. `attachment_objects_confirmed_at_check` ties
--     `deleted_confirmed` to `deletion_confirmed_at`; this file writes neither, so the transition
--     `uploaded -> deletion_eligible` cannot violate it. `attachment_objects_uploaded_at_check` is
--     untouched (`uploaded_at` is preserved, never cleared). Registry rows are NEVER deleted here —
--     erasure is a state transition ending in `deleted_confirmed`, per the table's own comment.
--
-- ACCEPTANCE MAPPING (how "the queue contains only objects satisfying the documented
-- unreferenced/expired state" is met, and where it is deliberately narrower than ADR step 3):
--   Every row this function transitions is, at mark time and under lock: `lifecycle_state =
--   'uploaded'`, `object_class <> 'unknown'`, and named by ZERO rows of
--   `attachment_object_references` — the documented unreferenced state proven by probe J (AUDIT-098),
--   where a referenced message_attachment, group_photo and thumbnail were all non-candidates while the
--   unreferenced uploaded object was the only candidate. Nothing else moves: referenced, `unknown`,
--   `reserved`, already-marked and missing rows are counted and skipped, never marked. The
--   "expired" half of the acceptance is the grace/expiry policy, which is an OPEN ADR 0070 decision
--   and is therefore NOT implemented; the documented consequence is that marking is not yet
--   policy-complete and the knob stays closed. Expired RESERVATIONS are a different, already-shipped
--   path (`sweep_expired_upload_reservations`, P06-007) and are not touched here.
--
-- VERIFICATION: applying this file is an owner action (`supabase db push` against
--   wflcfgmqwymgqnuuxwqc per docs/qa/p06-isolated-verification-runbook.md §2); the agent deploys
--   nothing. Acceptance is verified by probe K (runbook §6g), designed and PRE-REGISTERED but NOT run
--   here: it writes fixtures and flips the knob inside a self-rolling-back transaction, so it needs
--   its own explicit owner approval. Live BASE-K before deploy (read-only, 2026-11-10): ledger 88
--   head 20270118121400; retention_config = orphan_cleanup_enabled 'false', reference_model_verified
--   'false', tombstone_ttl_days 30 (3 keys, so the CHECK must be extended); guard
--   attachment_reference_guard_enabled 'true'; registry 23 all `uploaded`; deletion_eligible 0;
--   deletion_queued 0; references 23; predicate 0; catalog 37; journal 24; retention_run_log 17;
--   messages 370; message_tombstones 0 (so a retention run currently deletes no message); pg_cron
--   installed; live retention_run() does not call the predicate; no marking function exists.
--
-- NOTE FOR DEPLOYMENT: the Stage A scripts (tools/apply-dev-stage-a.sh,
--   tools/setup-dev-environment.sh) are RETIRED / N/A by owner decision 2026-11-10 (the second dev
--   project was deleted; both refuse to run), so their EXPECTED_TOTAL is historical and is
--   deliberately NOT bumped here. The deploy path is `supabase db push` per runbook §2 (owner-run).
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. The fail-closed marking knob
-- ---------------------------------------------------------------------------------------------

alter table public.retention_config
    drop constraint if exists retention_config_key_check;

alter table public.retention_config
    add constraint retention_config_key_check
    check (key in (
        'retention_tombstone_ttl_days',
        'retention_storage_orphan_cleanup_enabled',
        'retention_storage_reference_model_verified',
        'retention_attachment_marking_enabled'
    ));

-- Shipped CLOSED. Inserted, not merely allowed: the read is `is distinct from 'true'`, so a missing
-- row would also be closed, but an explicit row makes the state visible to the owner and gives the
-- enablement step (an owner action, P06-030/P06-056 territory) something to update.
insert into public.retention_config (key, value, updated_by)
values ('retention_attachment_marking_enabled', 'false', null)
on conflict (key) do update
    set value = 'false',
        updated_at = now(),
        updated_by = null;

comment on constraint retention_config_key_check on public.retention_config is
    'Allowed retention keys, including the closed Storage reference-model verification gate and the '
    'P06-023 attachment-marking knob, which ships closed and must stay closed until the run log can '
    'record marking (P06-033) and the ADR 0070 grace/expiry decision is made.';

-- ---------------------------------------------------------------------------------------------
-- 2. The marking function: uploaded -> deletion_eligible, under lock, knob-gated
-- ---------------------------------------------------------------------------------------------

create or replace function public.mark_attachment_deletion_candidates(
    p_batch_limit integer default 200
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit                 integer;
    v_enabled               text;
    v_reference_model       text;
    v_row                   record;
    v_state                 text;
    v_class                 text;
    v_examined              integer := 0;
    v_marked                integer := 0;
    v_skipped_referenced    integer := 0;
    v_skipped_state_changed integer := 0;
    v_skipped_missing       integer := 0;
    v_rows                  integer;
begin
    v_limit := coalesce(p_batch_limit, 200);
    if v_limit < 1 or v_limit > 5000 then
        raise exception 'mark_attachment_deletion_candidates: p_batch_limit must be between 1 and 5000';
    end if;

    select value into v_enabled
    from public.retention_config
    where key = 'retention_attachment_marking_enabled';

    select value into v_reference_model
    from public.retention_config
    where key = 'retention_storage_reference_model_verified';

    -- CLOSED unless explicitly 'true'. A missing row, NULL or any other string means closed, so the
    -- scheduled daily retention run marks nothing until an owner opens this on purpose.
    if v_enabled is distinct from 'true' then
        return jsonb_build_object(
            'marking_enabled',          false,
            'batch_limit',              v_limit,
            'examined',                 0,
            'marked',                   0,
            'skipped_referenced',       0,
            'skipped_state_changed',    0,
            'skipped_missing',          0,
            'reference_model_verified', coalesce(v_reference_model, 'false'),
            'storage_objects_written',  0,
            'rows_deleted',             0,
            'storage_api_called',       false,
            'queued_for_worker',        0,
            'reason',                   'knob_closed'
        );
    end if;

    -- The P06-022 predicate supplies the candidate set (uploaded, known class, zero references,
    -- oldest state change first). It is STABLE, so this is one snapshot; every condition is
    -- re-verified under the row lock below before anything is written.
    for v_row in
        select c.id
        from public.attachment_deletion_candidates() c
        order by c.state_changed_at, c.id
        limit v_limit
    loop
        v_examined := v_examined + 1;

        -- Lock the registry row. A concurrent `attach_object_reference` INSERT takes FOR KEY SHARE on
        -- this row through the foreign key, and FOR KEY SHARE conflicts with FOR UPDATE, so the
        -- reference attach waits for this transaction instead of racing it (ADR 0070 step 3: claiming
        -- an object must prevent concurrent new references to it).
        select o.lifecycle_state, o.object_class into v_state, v_class
        from public.attachment_objects o
        where o.id = v_row.id
        for update;

        if not found then
            -- Deleted out from under us (only the P06-007 sweeper may delete registry rows, and only
            -- expired unreferenced reservations). Nothing to mark; report, do not guess.
            v_skipped_missing := v_skipped_missing + 1;
            continue;
        end if;

        -- A reference that committed before this call is authoritative: the object is somebody's live
        -- attachment identity and must not be marked. This is the acceptance's core case.
        if exists (select 1 from public.attachment_object_references r where r.object_id = v_row.id) then
            v_skipped_referenced := v_skipped_referenced + 1;
            continue;
        end if;

        -- Re-check state and class under the lock: a concurrent promotion, capture or an earlier
        -- marking run must win over a stale snapshot. An `unknown`-class object is quarantined from
        -- marking exactly as it is from the predicate (ADR 0070: unknown migrations fail closed).
        if v_state is distinct from 'uploaded' or v_class is null or v_class = 'unknown' then
            v_skipped_state_changed := v_skipped_state_changed + 1;
            continue;
        end if;

        -- The guard is repeated in the UPDATE so a lost race writes zero rows rather than overwriting
        -- the winner. deletion_confirmed_at is never touched: the CHECK ties it to `deleted_confirmed`
        -- only, and this transition is neither.
        update public.attachment_objects
           set lifecycle_state = 'deletion_eligible',
               state_changed_at = now()
         where id = v_row.id
           and lifecycle_state = 'uploaded'
           and object_class <> 'unknown'
           and deletion_confirmed_at is null;

        get diagnostics v_rows = row_count;
        if v_rows = 1 then
            v_marked := v_marked + 1;
        else
            v_skipped_state_changed := v_skipped_state_changed + 1;
        end if;
    end loop;

    -- Nothing here is a claim about bytes: storage.objects was never read or written, no Storage API
    -- was called, no row was deleted, and no object was handed to a worker (there is no worker yet).
    return jsonb_build_object(
        'marking_enabled',          true,
        'batch_limit',              v_limit,
        'examined',                 v_examined,
        'marked',                   v_marked,
        'skipped_referenced',       v_skipped_referenced,
        'skipped_state_changed',    v_skipped_state_changed,
        'skipped_missing',          v_skipped_missing,
        'reference_model_verified', coalesce(v_reference_model, 'false'),
        'storage_objects_written',  0,
        'rows_deleted',             0,
        'storage_api_called',       false,
        'queued_for_worker',        0,
        'eligible_now', (
            select count(*) from public.attachment_objects
             where lifecycle_state = 'deletion_eligible')
    );
end;
$$;

comment on function public.mark_attachment_deletion_candidates(integer) is
    'P06-023 marking step: transitions registry rows from `uploaded` to `deletion_eligible` when the '
    'P06-022 predicate returned them AND they still have zero references, are still `uploaded` and are '
    'still a known class when re-checked under a FOR UPDATE row lock (which also blocks a concurrent '
    'reference attach through the foreign key''s FOR KEY SHARE). Marks NOTHING unless '
    'retention_config.retention_attachment_marking_enabled is exactly ''true''; it ships ''false''. '
    'Bounded to p_batch_limit examined rows (1..5000). Marks only: deletes no row, writes no '
    'physical_state, calls no Storage API, never reads or writes storage.objects, does not enqueue '
    'work for a worker (no lease/queue exists: P06-024/P06-029), implements no grace or expiry (an '
    'open ADR 0070 decision) and checks no object_generation (unverified format: P06-024). A mark is '
    'not permission to erase and not evidence that erasure works.';

-- ---------------------------------------------------------------------------------------------
-- 3. Retention marks transactionally. Everything else about retention is preserved verbatim from
--    20270118120300 (P00-032 containment): tombstone TTL cleanup, the absent Storage orphan sweep,
--    the run-log write, the MC031 failure path and owner-only EXECUTE.
-- ---------------------------------------------------------------------------------------------

create or replace function public.retention_run()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_tombstone_ttl_days integer := 30;
    v_log_id uuid;
    v_tombstones_deleted integer := 0;
    v_hidden_deleted integer := 0;  -- Legacy RPC/audit field; zero for new runs.
    v_storage_orphans_deleted integer := 0;
    v_marking jsonb;
    v_error_message text;
begin
    select coalesce((value)::integer, 30) into v_tombstone_ttl_days
    from public.retention_config where key = 'retention_tombstone_ttl_days';

    insert into public.retention_run_log (started_at, status)
    values (now(), 'running')
    returning id into v_log_id;

    -- Tombstone TTL cleanup remains safe: sync clients receive removed_ids before hard deletion.
    delete from public.messages m
    using public.message_tombstones t
    where m.id = t.message_id
      and t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    get diagnostics v_tombstones_deleted = row_count;

    delete from public.message_tombstones t
    where t.deleted_at <= now() - (v_tombstone_ttl_days || ' days')::interval;

    -- Per-user hidden markers have no TTL while their message exists.
    -- Storage orphan sweep is intentionally absent. No storage.objects DELETE is executed here.
    -- The closed `retention_storage_reference_model_verified` flag is not a permission to use the
    -- old direct-SQL path; P06 must replace this function before physical cleanup resumes.

    -- P06-023: mark deletion candidates INSIDE this transaction, so the marking commits or rolls back
    -- with the run that decided it (ADR 0070: capture/queue and the relational transition commit
    -- together or neither does). This marks registry state only. It deletes no Storage metadata, calls
    -- no Storage API and hands nothing to a worker; with the knob closed it marks nothing at all. The
    -- counts are returned, NOT persisted: retention_run_log keeps its existing columns because
    -- per-state run accounting is P06-033, and pg_cron discards this jsonb -- which is why the knob
    -- must stay closed until P06-033 can record a scheduled marking.
    v_marking := public.mark_attachment_deletion_candidates();

    update public.retention_run_log
    set finished_at = now(),
        tombstones_deleted = v_tombstones_deleted,
        hidden_deleted = v_hidden_deleted,
        storage_orphans_deleted = v_storage_orphans_deleted,
        status = 'completed'
    where id = v_log_id;

    return jsonb_build_object(
        'tombstones_deleted', v_tombstones_deleted,
        'hidden_deleted', v_hidden_deleted,
        'storage_orphans_deleted', v_storage_orphans_deleted,
        'storage_cleanup_contained', true,
        'attachment_marking', v_marking,
        'status', 'completed'
    );

exception when others then
    v_error_message := sqlerrm;

    update public.retention_run_log
    set finished_at = now(),
        status = 'failed',
        error_message = v_error_message
    where id = v_log_id;

    raise exception 'retention_run failed: %', sqlerrm using errcode = 'MC031';
end;
$$;

comment on function public.retention_run() is
    'Daily retention job (pg_cron, 03:00 UTC) and owner-callable RPC. Preserves the P00-032 '
    'containment: tombstone TTL cleanup, no Storage orphan sweep, no storage.objects DELETE, and the '
    'closed reference-model flag. P06-023 adds one step: `mark_attachment_deletion_candidates()` runs '
    'inside the same transaction and reports its counts in the returned jsonb under '
    '`attachment_marking`. That step marks registry lifecycle state only and is inert while '
    'retention_attachment_marking_enabled is ''false'' (as shipped). It is not physical cleanup: no '
    'byte is erased, nothing is queued for a worker, and INC-002/SR-21 remain unmet until P06-024/029 '
    'and the owner enablement steps.';

-- Preserve owner-only execution from 20261110120000_restrict_retention_job.sql / 20270118120300.
revoke execute on function public.retention_run() from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges — P06-007/P06-009/P06-022's shape: an operator call goes to service_role only, and
--    to no client role. A client must never be able to mark an object deletion-eligible.
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.mark_attachment_deletion_candidates(integer)
    from public, anon, authenticated;
grant execute on function public.mark_attachment_deletion_candidates(integer)
    to service_role;

notify pgrst, 'reload schema';
