-- P06-027 — bounded retry/backoff and a dead-letter state for failed object deletion.
--
-- The defect, measured rather than assumed (AUDIT-121/122/126): a claimed object whose Storage deletion did not
-- succeed is left by `record_attachment_deletion_outcome` at `deletion_queued` with an honest `physical_state`
-- (`missing` or `failed`) and its lifecycle is deliberately NOT changed, because what a permanent failure implies is
-- ADR 0070's open decision. `claim_queued_attachment_deletions` only ever selects `deletion_eligible`, so that row is
-- never examined again. It does not loop — it simply sits there forever, which is the other half of the same defect:
-- a failure that neither retries nor ends.
--
-- The live instance is `06024000-0000-4000-8000-000000000002` (chat-media, `physical_state = 'missing'`, queued since
-- 2026-11-11 05:50) — a throwaway probe fixture whose bytes never existed. It has been visible and immobile since.
--
-- The design, stated because the constraints are the interesting part:
--
--   * RETRY happens on `deletion_queued` rows — NOT by changing the claim predicate, and not by inventing a new
--     lifecycle state. Re-queuing moves a row back to `deletion_eligible`, which is exactly the input the deployed
--     claim already accepts. No deployed function is replaced by this file.
--   * BACKOFF is enforced here, not at claim time: a row is only re-offered once `next_deletion_attempt_at` has
--     passed, so the wait is a property of the row rather than a promise the claim has to keep.
--   * BOUNDED: each recovery attempt increments `deletion_attempts`; at `p_max_attempts` the row is dead-lettered to
--     `quarantined` with `deletion_dead_lettered_at` set. Quarantined is terminal for every automatic path — the claim
--     ignores it, `register_attachment_object` refuses it, and `attachment_deletion_candidates()` never returns it.
--   * VISIBLE: `physical_state`, `physical_checked_at`, `deletion_attempts`, `next_deletion_attempt_at` and
--     `deletion_dead_lettered_at` all stay on the row. Dead-lettering does not hide anything; it stops the motion.
--   * RECOVERABLE: `requeue_quarantined_attachment_deletion()` exists so an owner decision can restart a
--     dead-lettered object deliberately, with its counter reset — never automatically.
--   * Nothing is deleted here. `storage.objects` is not touched, no registry row is removed, and no reference is
--     dropped. This file only moves rows between states that already exist.

-- ---------------------------------------------------------------------------------------------
-- 1. The three columns the retry needs
-- ---------------------------------------------------------------------------------------------

alter table public.attachment_objects
    add column if not exists deletion_attempts integer not null default 0;
alter table public.attachment_objects
    add column if not exists next_deletion_attempt_at timestamp with time zone;
alter table public.attachment_objects
    add column if not exists deletion_dead_lettered_at timestamp with time zone;

alter table public.attachment_objects
    add constraint attachment_objects_deletion_attempts_check
    check (deletion_attempts >= 0);

-- One-way on purpose: a row that carries a dead-letter timestamp must be `quarantined`, so the flag can never lie
-- about the state. The converse is not constrained, because `quarantined` is a state other code already treats as a
-- refusal target and a future writer must not be broken by a column added for this box — the asymmetry is recorded
-- here rather than hidden, and `requeue_quarantined_attachment_deletion` clears both fields together.
alter table public.attachment_objects
    add constraint attachment_objects_dead_letter_check
    check (deletion_dead_lettered_at is null or lifecycle_state = 'quarantined');

comment on column public.attachment_objects.deletion_attempts is
    'P06-027: how many times a failed deletion has been re-offered. Incremented only by '
    'recover_stuck_attachment_deletions(); reaching p_max_attempts dead-letters the row.';
comment on column public.attachment_objects.next_deletion_attempt_at is
    'P06-027: earliest moment this row may be re-offered. Enforced by the recovery function, not by the claim, so the '
    'backoff is a property of the row and survives any change to how the worker is scheduled.';
comment on column public.attachment_objects.deletion_dead_lettered_at is
    'P06-027: set when the retry budget was exhausted and the row moved to `quarantined`. Terminal for every '
    'automatic path; only an explicit requeue clears it.';

-- The recovery scan: only non-confirmed, physically unsuccessful rows that are sitting in the queue.
create index if not exists attachment_objects_retry_idx
    on public.attachment_objects (next_deletion_attempt_at, state_changed_at)
    where lifecycle_state = 'deletion_queued'
      and physical_state in ('missing', 'failed');

-- ---------------------------------------------------------------------------------------------
-- 2. Recovery: retry, backoff, dead-letter — dry by default
-- ---------------------------------------------------------------------------------------------

create or replace function public.recover_stuck_attachment_deletions(
    p_max_attempts        integer default 3,
    p_base_backoff_seconds integer default 900,
    p_batch_limit         integer default 200,
    p_dry_run             boolean default true
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_max     integer := greatest(1, least(coalesce(p_max_attempts, 3), 20));
    v_base    integer := greatest(0, least(coalesce(p_base_backoff_seconds, 900), 86400));
    v_limit   integer := greatest(0, least(coalesce(p_batch_limit, 200), 5000));
    v_dry     boolean := coalesce(p_dry_run, true);
    v_row     record;
    v_attempts integer;
    v_backoff integer;
    v_next    timestamp with time zone;
    v_requeued integer := 0;
    v_dead     integer := 0;
    v_waiting  integer := 0;
    v_items    jsonb   := '[]'::jsonb;
begin
    for v_row in
        select o.id,
               o.object_path,
               o.deletion_attempts,
               o.physical_state,
               o.next_deletion_attempt_at,
               coalesce(o.physical_checked_at, o.state_changed_at) as since
        from public.attachment_objects o
        where o.lifecycle_state = 'deletion_queued'
          and o.deletion_confirmed_at is null
          and o.physical_state in ('missing', 'failed')
        order by coalesce(o.next_deletion_attempt_at, o.state_changed_at), o.id
        limit v_limit
        for update
    loop
        v_attempts := coalesce(v_row.deletion_attempts, 0);
        -- Exponential, capped at a day: base * 2^attempts, so a row that keeps failing is offered less and less often
        -- and never more often than the base interval.
        v_backoff := least(v_base * (2 ^ v_attempts)::integer, 86400);
        v_next    := coalesce(v_row.next_deletion_attempt_at, v_row.since + make_interval(secs => v_backoff));

        if now() < v_next then
            v_waiting := v_waiting + 1;
            v_items := v_items || jsonb_build_object(
                'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
                'decision', 'waiting',
                'physical_state', v_row.physical_state,
                'attempts', v_attempts,
                'next_attempt_in_seconds', ceil(extract(epoch from (v_next - now())))::integer);
            continue;
        end if;

        if v_attempts + 1 >= v_max then
            v_dead := v_dead + 1;
            v_items := v_items || jsonb_build_object(
                'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
                'decision', 'dead_letter',
                'physical_state', v_row.physical_state,
                'attempts', v_attempts + 1);
            if not v_dry then
                update public.attachment_objects
                   set lifecycle_state       = 'quarantined',
                       deletion_attempts     = v_attempts + 1,
                       deletion_dead_lettered_at = now(),
                       next_deletion_attempt_at  = null,
                       state_changed_at      = now()
                 where id = v_row.id
                   and lifecycle_state = 'deletion_queued';
            end if;
            continue;
        end if;

        v_requeued := v_requeued + 1;
        v_items := v_items || jsonb_build_object(
            'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
            'decision', 'requeue',
            'physical_state', v_row.physical_state,
            'attempts', v_attempts + 1,
            'backoff_seconds_next', least(v_base * (2 ^ (v_attempts + 1))::integer, 86400));
        if not v_dry then
            -- Back to `deletion_eligible`: the input the deployed claim already accepts. The new
            -- `next_deletion_attempt_at` is what stops a failure from being re-offered immediately.
            update public.attachment_objects
               set lifecycle_state          = 'deletion_eligible',
                   deletion_attempts        = v_attempts + 1,
                   next_deletion_attempt_at = now() + make_interval(secs => least(v_base * (2 ^ (v_attempts + 1))::integer, 86400)),
                   state_changed_at         = now()
             where id = v_row.id
               and lifecycle_state = 'deletion_queued'
               and deletion_confirmed_at is null;
        end if;
    end loop;

    return jsonb_build_object(
        'report', 'recover_stuck_attachment_deletions',
        'dry_run', v_dry,
        'max_attempts', v_max,
        'base_backoff_seconds', v_base,
        'requeued', case when v_dry then 0 else v_requeued end,
        'would_requeue', case when v_dry then v_requeued else 0 end,
        'dead_lettered', case when v_dry then 0 else v_dead end,
        'would_dead_letter', case when v_dry then v_dead else 0 end,
        'waiting', v_waiting,
        'items', v_items,
        'guarantees', jsonb_build_object(
            'deletes_nothing', true,
            'touches_no_storage_object', true,
            'removes_no_reference', true,
            'terminates', true,
            'dry_by_default', true
        )
    );
end;
$$;

comment on function public.recover_stuck_attachment_deletions(integer, integer, integer, boolean) is
    'P06-027: re-offers a failed object deletion with exponential backoff and dead-letters it to `quarantined` after '
    'p_max_attempts. Failures stay visible on the row and cannot repeat forever. Dry by default; deletes nothing.';

-- ---------------------------------------------------------------------------------------------
-- 3. The deliberate way back out of a dead letter
-- ---------------------------------------------------------------------------------------------

create or replace function public.requeue_quarantined_attachment_deletion(p_object_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_state text;
    v_rows  integer;
begin
    if p_object_id is null then
        raise exception 'requeue_quarantined_attachment_deletion: p_object_id must not be null';
    end if;

    select o.lifecycle_state into v_state
    from public.attachment_objects o
    where o.id = p_object_id
    for update;

    if not found then
        return jsonb_build_object('requeued', false, 'reason', 'object_not_in_registry');
    end if;

    -- Only a dead letter can be requeued. Anything else is refused rather than silently moved, so this function
    -- cannot become a second, quieter path into the deletion queue.
    if v_state is distinct from 'quarantined' then
        return jsonb_build_object('requeued', false, 'reason', 'not_quarantined', 'lifecycle_state', v_state);
    end if;

    -- A requeue is an owner decision, so the budget starts again from zero — but only here, never on a timer.
    update public.attachment_objects
       set lifecycle_state          = 'deletion_eligible',
           deletion_attempts        = 0,
           deletion_dead_lettered_at = null,
           next_deletion_attempt_at  = null,
           state_changed_at         = now()
     where id = p_object_id
       and lifecycle_state = 'quarantined';

    get diagnostics v_rows = row_count;

    return jsonb_build_object('requeued', v_rows = 1, 'lifecycle_state', 'deletion_eligible', 'attempts_reset', true);
end;
$$;

comment on function public.requeue_quarantined_attachment_deletion(uuid) is
    'P06-027: the only way out of a dead letter. Refuses anything not `quarantined`, resets the attempt budget, and '
    'returns the row to `deletion_eligible`. Operator-only by design.';

-- ---------------------------------------------------------------------------------------------
-- 4. Privileges — operator-only, matching every other lifecycle function
-- ---------------------------------------------------------------------------------------------

revoke all on function public.recover_stuck_attachment_deletions(integer, integer, integer, boolean) from public;
revoke all on function public.recover_stuck_attachment_deletions(integer, integer, integer, boolean) from anon, authenticated;
grant execute on function public.recover_stuck_attachment_deletions(integer, integer, integer, boolean) to service_role;

revoke all on function public.requeue_quarantined_attachment_deletion(uuid) from public;
revoke all on function public.requeue_quarantined_attachment_deletion(uuid) from anon, authenticated;
grant execute on function public.requeue_quarantined_attachment_deletion(uuid) to service_role;
