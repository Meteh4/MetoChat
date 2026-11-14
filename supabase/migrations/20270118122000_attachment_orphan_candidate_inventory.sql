-- P06-035: the separately reviewed orphan-candidate inventory — historical catalog objects with no
-- registry row, listed per object, redacted, and explicitly NOT a deletion plan.
--
-- WHY THIS EXISTS. ADR 0070's lifecycle table closes with: "Historical or unclassifiable objects are
-- unknown/quarantined, not deletion candidates. Backfill must preserve independently discoverable
-- references, never guess ownership or assume a missing catalog row proves bytes are gone." Until now
-- that sentence had no artifact: the dry-run report (20270118121700) counts registry rows, so an
-- object that was never registered is invisible to every safety check the audit has. P06-031's own
-- header names the gap — "a per-object inventory is a different, separately reviewed artifact
-- (P06-035)" — and this file is that artifact.
--
-- THE LIVE HOLE IT MAKES VISIBLE (read 2026-11-11, project wflcfgmqwymgqnuuxwqc, ledger 93 head
-- 20270118121900): storage.objects holds 37 rows, attachment_objects holds 25, and 19 catalog objects
-- have no registry row at all — 13 of them in `chat-media` — totalling 39 367 022 bytes, oldest
-- 2026-10-23. Zero of the 19 has a storage_deletion_journal row, so nothing has ever attempted to
-- erase them. They are not deletion candidates and this file does not treat them as such.
--
-- WHAT THIS FILE DOES — one additive, read-only function, nothing else:
--   * Creates `public.attachment_orphan_candidate_inventory(p_limit integer default 500)`
--     RETURNS jsonb, LANGUAGE sql, STABLE, SECURITY DEFINER, `search_path = ''`, service_role only.
--   * Reports the basis (catalog rows, registry rows, unregistered rows, and — separately —
--     registry rows whose catalog object is gone, which is P06-034's subject, not this one).
--   * Groups unregistered objects by bucket and by age band, so the owner can review scale without
--     reading a single path.
--   * Lists each unregistered object with a STABLE sha256 fingerprint of `bucket_id`/`name`, its
--     bucket, its size, its age in days, whether a journal row exists, and the disposition
--     `quarantined_unknown`.
--   * States its own guarantees and blind spots inside the payload, so a consumer cannot mistake the
--     inventory for a to-do list.
--
-- WHAT IT DELIBERATELY DOES NOT DO:
--   * No write of any kind — no INSERT, UPDATE, DELETE, no config key, no knob, no queue transition,
--     no journal row, no run-log row. It cannot mark, claim or delete, and nothing calls it.
--   * No `object_path`, no `owner_uuid`, no `content_type`, no metadata value. The fingerprint is
--     reproducible across invocations (so two reviews can be compared) but the path itself never
--     leaves the function.
--   * No claim that an unregistered object is orphaned. The registry may be incomplete; a reference
--     can exist that was never captured, and a missing registry row is not evidence that anything is
--     unreferenced. That is why the disposition is `quarantined_unknown` and there is no field named
--     `deletable`, `safe_to_delete` or `candidate`.
--   * No deletion path, and none added. The retention definition (20270118121600) touches only
--     registry rows in a deletable lifecycle state, and the worker (20270118121800) claims only
--     `deletion_eligible` rows, so an object with no registry row cannot be reached by either. That
--     is the acceptance's substance: "unknown historical objects are not bulk-deleted by assumption"
--     — they are not reachable at all.
--
-- ACCESS: EXECUTE revoked from public, anon and authenticated, granted to service_role only — the
-- same shape as the predicate, the marking step, the dry-run report and the worker's functions. A
-- client `rpc()` call fails with 42501.
--
-- WHAT THE ACCEPTANCE STILL NEEDS: the deployed function's output, read back from production after
-- `supabase db push`. A migration that exists is not a review that happened.

create or replace function public.attachment_orphan_candidate_inventory(
    p_limit integer default 500
) returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    with limits as (
        select case
                   -- NULL means "use the default", not "give me one row": an explicit NULL arrives
                   -- whenever a caller passes the parameter through, and silently truncating the
                   -- review to a single item would be the worst possible reading of that.
                   when p_limit is null then 500
                   when p_limit < 1 then 1
                   when p_limit > 5000 then 5000
                   else p_limit
               end as item_limit
    ),
    catalog as (
        select o.bucket_id,
               o.name,
               -- A non-numeric metadata size must not break the whole review, so it is reported as
               -- unknown rather than raised. A review that fails on one odd row reviews nothing.
               case
                   when o.metadata->>'size' ~ '^[0-9]+$' then (o.metadata->>'size')::bigint
               end as size_bytes,
               o.created_at
        from storage.objects o
    ),
    unregistered as (
        select c.bucket_id,
               c.size_bytes,
               c.created_at,
               encode(
                   sha256(convert_to(c.bucket_id || chr(31) || c.name, 'UTF8')),
                   'hex'
               ) as fingerprint,
               exists (
                   select 1
                   from public.storage_deletion_journal j
                   where j.bucket_id = c.bucket_id
                     and j.object_name = c.name
               ) as has_journal_row,
               case
                   when c.created_at is null then null
                   else floor(extract(epoch from (current_timestamp - c.created_at)) / 86400)::integer
               end as age_days
        from catalog c
        where not exists (
            select 1
            from public.attachment_objects a
            where a.bucket_id = c.bucket_id
              and a.object_path = c.name
        )
    ),
    limited as (
        select u.*
        from unregistered u
        order by u.created_at nulls first, u.fingerprint
        limit (select l.item_limit from limits l)
    ),
    bucket_totals as (
        select u.bucket_id,
               count(*)                              as objects,
               coalesce(sum(u.size_bytes), 0)        as bytes
        from unregistered u
        group by u.bucket_id
    ),
    item_total as (select count(*) as total from unregistered),
    item_shown as (select count(*) as shown from limited)
    select jsonb_build_object(
        'report', 'attachment_orphan_candidate_inventory',
        'generated_at', current_timestamp,
        'basis', jsonb_build_object(
            'catalog_total',        (select count(*) from catalog),
            'registry_total',       (select count(*) from public.attachment_objects),
            'unregistered_total',   (select total from item_total),
            'registry_without_catalog_row', (
                select count(*)
                from public.attachment_objects a
                where not exists (
                    select 1
                    from storage.objects o
                    where o.bucket_id = a.bucket_id
                      and o.name = a.object_path
                )
            )
        ),
        'by_bucket', coalesce((
            select jsonb_agg(
                       jsonb_build_object(
                           'bucket_id', b.bucket_id,
                           'objects',   b.objects,
                           'bytes',     b.bytes
                       )
                       order by b.objects desc, b.bucket_id
                   )
            from bucket_totals b
        ), '[]'::jsonb),
        'age_buckets', (
            select jsonb_build_object(
                       'older_than_90_days', count(*) filter (where u.age_days >= 90),
                       'days_30_to_90',      count(*) filter (where u.age_days >= 30 and u.age_days < 90),
                       'days_7_to_30',       count(*) filter (where u.age_days >= 7  and u.age_days < 30),
                       'under_7_days',       count(*) filter (where u.age_days < 7),
                       'unknown_age',        count(*) filter (where u.age_days is null)
                   )
            from unregistered u
        ),
        'summary', jsonb_build_object(
            'objects',    (select total from item_total),
            'bytes',      coalesce((select sum(u.size_bytes) from unregistered u), 0),
            'in_journal', (select count(*) from unregistered u where u.has_journal_row)
        ),
        'items', coalesce((
            select jsonb_agg(
                       jsonb_build_object(
                           'fingerprint',      l.fingerprint,
                           'bucket_id',        l.bucket_id,
                           'size_bytes',       l.size_bytes,
                           'age_days',         l.age_days,
                           'has_journal_row',  l.has_journal_row,
                           'disposition',      'quarantined_unknown'
                       )
                       order by l.created_at nulls first, l.fingerprint
                   )
            from limited l
        ), '[]'::jsonb),
        'items_truncated', (select total from item_total) > (select shown from item_shown),
        'guarantees', jsonb_build_object(
            'deletes_nothing',              true,
            'marks_nothing',                true,
            'queues_nothing',               true,
            'writes_no_audit_row',          true,
            'consumed_by_retention',        false,
            'consumed_by_worker',           false,
            'is_a_deletion_plan',           false,
            'requires_separate_owner_decision', true
        ),
        'blind_spots', jsonb_build_array(
            'An unregistered object is NOT proven orphaned: the registry may be incomplete, and a missing registry row is not evidence that no reference exists.',
            'registry_without_catalog_row counts registry rows whose catalog object is gone; erasure confirmation and repair there is P06-034, not this inventory.',
            'Only storage.objects is visible. Object versions in other buckets, and bytes reachable outside the catalog, are not inventoried.',
            'items is truncated to the requested limit while every count in summary and by_bucket is complete; items_truncated says which.',
            'Fingerprints are stable across invocations so two reviews can be compared, and are not secret: they are exposed only to service_role.'
        )
    )
$$;

revoke all on function public.attachment_orphan_candidate_inventory(integer) from public;
revoke all on function public.attachment_orphan_candidate_inventory(integer) from anon;
revoke all on function public.attachment_orphan_candidate_inventory(integer) from authenticated;
grant execute on function public.attachment_orphan_candidate_inventory(integer) to service_role;

comment on function public.attachment_orphan_candidate_inventory(integer) is
    'P06-035: read-only, redacted, per-object inventory of catalog objects with no registry row. '
    'Quarantined unknowns, not deletion candidates. Deletes, marks and queues nothing; nothing calls it.';
