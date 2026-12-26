-- P06-034 — reconcile registry rows whose physical object is not there.
--
-- The registry's job is to know whether bytes exist. It can be wrong in one direction that matters: a row can sit at
-- `uploaded` (which means "the bytes are there") while `storage.objects` has no such object. Measured on the live
-- project 2026-11-11: of 44 registry rows, 13 have no catalog row — 7 are `deleted_confirmed`, which is what erasure
-- is supposed to look like, 1 is the dead letter from P06-027, and **5 are `uploaded` rows whose bytes are gone**
-- (4 sticker objects and 1 DSAR export object), every one of them still carrying a reference. Those five are the
-- defect: live references pointing at objects that no longer exist, with the registry claiming the opposite.
--
-- What this file does:
--
--   * REPORTS the discrepancy, classified, with counts and fingerprints — including the 7 confirmed erasures, because
--     a report that only shows problems cannot be checked against the registry total.
--   * REPAIRS the one field it is entitled to repair: `physical_state`. A row whose catalog object is absent stops
--     claiming `unknown` and starts claiming `missing`, with `physical_checked_at` recording when that was decided.
--
-- What it deliberately does NOT do, and why each omission is the point rather than a gap:
--
--   * It never changes `lifecycle_state`. Whether a missing-but-referenced object should be restored, tolerated, or
--     declared lost is a policy decision with a user-visible outcome. Moving it would be the audit deciding.
--   * It never deletes or edits a reference. The references are the evidence that something is pointing at nothing;
--     removing them would erase the finding.
--   * It never guesses ownership. `owner_uuid` is left exactly as it is, including null.
--   * It never touches `storage.objects`. This is a read against the catalog and a write against the registry.
--   * It does not enqueue phantoms. A registry row with no catalog object and no reference could legitimately be
--     queued for deletion, but marking is P06-022/P06-023's decision surface, and that count is 0 today — shipping an
--     untested branch to handle a case nobody can observe is how guesses enter a lifecycle.

-- ---------------------------------------------------------------------------------------------
-- 1. The report — read-only, and the acceptance query
-- ---------------------------------------------------------------------------------------------

create or replace function public.attachment_registry_catalog_report(p_limit integer default 500)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
    v_limit integer := greatest(0, least(coalesce(p_limit, 500), 5000));
    v_out   jsonb;
begin
    with gap as (
        select a.id,
               a.bucket_id,
               a.object_path,
               a.object_class,
               a.lifecycle_state,
               a.physical_state,
               a.owner_uuid is null as owner_unknown,
               coalesce(a.physical_checked_at, a.state_changed_at) as since,
               exists (select 1 from public.attachment_object_references r where r.object_id = a.id) as referenced,
               case
                   when a.lifecycle_state = 'deleted_confirmed' then 'expected_after_erasure'
                   when a.lifecycle_state = 'quarantined'      then 'dead_letter'
                   when exists (select 1 from public.attachment_object_references r where r.object_id = a.id)
                        then 'referenced_object_missing'
                   else 'phantom_without_reference'
               end as classification
        from public.attachment_objects a
        where not exists (
            select 1
            from storage.objects o
            where o.bucket_id = a.bucket_id
              and o.name = a.object_path
        )
    )
    select jsonb_build_object(
        'report', 'attachment_registry_catalog_report',
        'generated_at', now(),
        'limit', v_limit,
        'summary', (
            select jsonb_build_object(
                'registry_rows', (select count(*) from public.attachment_objects),
                'catalog_rows', (select count(*) from storage.objects),
                'catalog_absent', count(*),
                'expected_after_erasure', count(*) filter (where classification = 'expected_after_erasure'),
                'referenced_object_missing', count(*) filter (where classification = 'referenced_object_missing'),
                'phantom_without_reference', count(*) filter (where classification = 'phantom_without_reference'),
                'dead_letter', count(*) filter (where classification = 'dead_letter'),
                'claiming_uploaded_while_absent', count(*) filter (where lifecycle_state = 'uploaded'),
                'physical_state_unknown_while_absent', count(*) filter (where physical_state = 'unknown')
            )
            from gap
        ),
        'by_class', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'object_class', t.object_class,
                       'classification', t.classification,
                       'rows', t.n,
                       'claiming_uploaded', t.uploaded) order by t.object_class, t.classification)
            from (
                select object_class, classification, count(*) as n,
                       count(*) filter (where lifecycle_state = 'uploaded') as uploaded
                from gap group by object_class, classification
            ) t
        ), '[]'::jsonb),
        'items', coalesce((
            select jsonb_agg(jsonb_build_object(
                       'fingerprint', encode(sha256(convert_to(t.object_path, 'UTF8')), 'hex'),
                       'bucket_id', t.bucket_id,
                       'object_class', t.object_class,
                       'lifecycle_state', t.lifecycle_state,
                       'physical_state', t.physical_state,
                       'classification', t.classification,
                       'owner_unknown', t.owner_unknown,
                       'age_days', extract(day from now() - t.since)::integer) order by t.since)
            from (select * from gap order by since limit v_limit) t
        ), '[]'::jsonb),
        'items_truncated', (select count(*) > v_limit from gap),
        'guarantees', jsonb_build_object(
            'writes_nothing', true,
            'changes_no_lifecycle_state', true,
            'touches_no_reference', true,
            'guesses_no_ownership', true,
            'touches_storage_objects_read_only', true
        ),
        'blind_spots', jsonb_build_array(
            'Absence from storage.objects is evidence about the catalog, not about the bytes: an object reachable by '
            'another route would look identical here.',
            'A confirmed erasure and a vanished object are both "absent", and only lifecycle_state distinguishes them; '
            'this report does not verify that an erasure was actually recorded by the worker.',
            'object_generation is unfilled on every row, so a re-created object with the same path cannot be told '
            'apart from the original (P06-024 territory).'
        )
    ) into v_out;

    return v_out;
end;
$$;

comment on function public.attachment_registry_catalog_report(integer) is
    'P06-034: registry rows with no catalog object, classified as expected erasures, referenced objects that are '
    'missing, phantoms without references and dead letters. Read-only; changes no lifecycle state and no reference.';

-- ---------------------------------------------------------------------------------------------
-- 2. The repair — one field, dry by default
-- ---------------------------------------------------------------------------------------------

create or replace function public.reconcile_registry_physical_state(
    p_limit   integer default 500,
    p_dry_run boolean default true
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit    integer := greatest(0, least(coalesce(p_limit, 500), 5000));
    v_dry      boolean := coalesce(p_dry_run, true);
    v_row      record;
    v_repaired integer := 0;
    v_items    jsonb   := '[]'::jsonb;
begin
    -- Only rows whose PHYSICAL STATE IS UNKNOWN are touched. A row already at `missing`, `failed` or `confirmed` has
    -- been inspected before; re-writing it would reset the clock that P06-027's backoff depends on. And only rows
    -- still on the deletion path are considered: a `deleted_confirmed` row is absent *because* it was erased, which is
    -- agreement, not a discrepancy.
    for v_row in
        select a.id, a.object_path, a.object_class
        from public.attachment_objects a
        where a.physical_state = 'unknown'
          and a.lifecycle_state in ('uploaded', 'deletion_eligible', 'deletion_queued')
          and not exists (
              select 1
              from storage.objects o
              where o.bucket_id = a.bucket_id
                and o.name = a.object_path
          )
        order by a.state_changed_at, a.id
        limit v_limit
        for update
    loop
        v_repaired := v_repaired + 1;
        v_items := v_items || jsonb_build_object(
            'fingerprint', encode(sha256(convert_to(v_row.object_path, 'UTF8')), 'hex'),
            'object_class', v_row.object_class,
            'physical_state_from', 'unknown',
            'physical_state_to', 'missing');

        if not v_dry then
            update public.attachment_objects
               set physical_state      = 'missing',
                   physical_checked_at = now()
             where id = v_row.id
               and physical_state = 'unknown';
        end if;
    end loop;

    return jsonb_build_object(
        'report', 'reconcile_registry_physical_state',
        'dry_run', v_dry,
        'repaired', case when v_dry then 0 else v_repaired end,
        'would_repair', case when v_dry then v_repaired else 0 end,
        'items', v_items,
        'guarantees', jsonb_build_object(
            'changes_no_lifecycle_state', true,
            'deletes_nothing', true,
            'edits_no_reference', true,
            'guesses_no_ownership', true,
            'touches_no_storage_object', true,
            'only_unknown_physical_state', true,
            'dry_by_default', true
        )
    );
end;
$$;

comment on function public.reconcile_registry_physical_state(integer, boolean) is
    'P06-034: corrects `physical_state` from unknown to missing for rows whose catalog object is absent, leaving '
    'lifecycle_state, ownership and references untouched. Dry by default; idempotent because a repaired row is no '
    'longer unknown.';

-- ---------------------------------------------------------------------------------------------
-- 3. Privileges
-- ---------------------------------------------------------------------------------------------

revoke all on function public.attachment_registry_catalog_report(integer) from public;
revoke all on function public.attachment_registry_catalog_report(integer) from anon, authenticated;
grant execute on function public.attachment_registry_catalog_report(integer) to service_role;

revoke all on function public.reconcile_registry_physical_state(integer, boolean) from public;
revoke all on function public.reconcile_registry_physical_state(integer, boolean) from anon, authenticated;
grant execute on function public.reconcile_registry_physical_state(integer, boolean) to service_role;
