-- P06-031: an owner-visible dry-run report of attachment deletion candidates — counts and reasons,
-- redacted, read-only.
--
-- ADR 0070 step 5 requires "redacted dry-run counts and explicit owner-controlled enablement", and
-- the box's acceptance is that the owner can review what would be deleted BEFORE enabling it. Until
-- now the only way to see the candidate set was to call the P06-022 predicate, which returns
-- `object_path` and `owner_uuid` per row — exactly the identifying detail a review document should
-- not carry — and which says nothing about WHY the other rows are not candidates.
--
-- WHAT THIS FILE DOES (one additive function, nothing else):
--   * Creates `public.attachment_deletion_dry_run_report() returns jsonb`, LANGUAGE sql, STABLE,
--     SECURITY DEFINER, `search_path = ''`, service_role only.
--   * Classifies EVERY registry row into one of four mutually exclusive buckets, in the same order
--     the P06-022 predicate applies its three conditions: not `uploaded` → `unknown` class → has a
--     reference → otherwise candidate.
--   * Cross-checks its own classification against the authoritative predicate and reports whether
--     they agree, so this report cannot silently drift from the thing it describes.
--   * Reports the knob states, the reference totals, the already-marked states, and an explicit
--     "what would happen if marking were enabled" block.
--
-- WHAT THIS FILE DELIBERATELY DOES NOT DO:
--   * No write of any kind. It marks nothing (P06-023), queues nothing, deletes nothing, and there is
--     no `insert`/`update`/`delete` anywhere in it.
--   * No `storage.objects` access and no Storage API call. Physical erasure is P06-024/P06-029; this
--     report is registry-only and says so in its own output.
--   * No grace or expiry logic. Whether a candidate must also be "expired" is an OPEN ADR 0070
--     decision, so the report states that no grace policy is applied rather than inventing one.
--   * No `physical_state` consultation (P06-034 reconciliation) and no view of unregistered
--     historical catalog objects (P06-035 inventory) — neither is visible from the registry, and the
--     output names both blind spots instead of implying full coverage.
--   * No new config key, no change to any existing knob, and no redefinition of `retention_run()`,
--     `mark_attachment_deletion_candidates(integer)` or `attachment_deletion_candidates()`. Deploying
--     this file changes no behaviour anywhere: nothing calls the report, and the marking knob stays
--     exactly as P06-023 shipped it ('false').
--   * No client half. There is no admin surface in this repository (`ProfileRetentionSheet` renders
--     three static tiles and no counts), so the owner reviews this report by calling the function
--     directly. Adding a screen is not part of this box.
--
-- REDACTION BOUNDARY (the "without exposing content" half of the acceptance). The output contains
-- aggregate counts, coarse category names (bucket id, object class, lifecycle state), two timestamps
-- and one distinct-owner COUNT. It never contains an `object_path`, an `owner_uuid` value, a
-- `content_type`, a reference id, ciphertext, a key, or any body bytes. A per-object inventory is a
-- different, separately reviewed artifact (P06-035); a count of affected accounts is reviewable
-- without identifying any account.
--
-- ACCESS: EXECUTE is revoked from public, anon and authenticated and granted to service_role, the
-- same shape as the predicate and the marking step. The owner reaches it as the function's owning
-- role; a client `rpc()` call fails with 42501.
--
-- ACCEPTANCE MAPPING: "the owner can review what would be deleted before enabling it" — the report
-- answers, in one read-only call and before any knob is opened: how many rows would transition, in
-- which buckets and classes, how many accounts and bytes that spans, why every other row is excluded,
-- whether the classification still agrees with the predicate, which knobs are currently closed, and —
-- stated explicitly rather than left to inference — that the number of objects that would be
-- PHYSICALLY deleted today is zero, because no worker exists.
--
-- BASE-M, read-only, live (2026-11-09, project wflcfgmqwymgqnuuxwqc, ledger 90 head
-- 20270118121600): registry 23 rows, all `lifecycle_state = 'uploaded'`; by class avatar 2,
-- sticker 20, dsar_export 1; references 23 rows over 23 distinct objects; predicate candidates 0 and
-- classified candidates 0, so all 23 fall in `excluded_referenced`; deletion_eligible 0,
-- deletion_queued 0; retention_config 4 keys with retention_attachment_marking_enabled = 'false',
-- retention_storage_orphan_cleanup_enabled = 'false', retention_storage_reference_model_verified =
-- 'false', retention_tombstone_ttl_days = 30; retention_run_log 19 rows over 15 columns;
-- storage.objects 37; storage_deletion_journal 24; messages 370; message_tombstones 0.

create or replace function public.attachment_deletion_dry_run_report()
returns jsonb
language sql
stable
security definer
set search_path = ''
as $$
    with classified as (
        select o.id,
               o.bucket_id,
               o.object_class,
               o.lifecycle_state,
               o.owner_uuid,
               o.size_bytes,
               o.state_changed_at,
               -- Same three conditions, in the same order, as attachment_deletion_candidates().
               case
                   when o.lifecycle_state <> 'uploaded' then 'excluded_not_uploaded'
                   when o.object_class = 'unknown'      then 'excluded_unknown_class'
                   when exists (
                            select 1
                            from public.attachment_object_references r
                            where r.object_id = o.id
                        )                                then 'excluded_referenced'
                   else 'candidate'
               end as classification
        from public.attachment_objects o
    )
    select jsonb_build_object(
        'report',            'attachment_deletion_dry_run',
        'report_version',    1,
        'generated_at',      now(),
        'scope',             'registry_only',
        'writes_performed',  0,
        'storage_objects_read', false,

        'knobs', jsonb_build_object(
            'retention_attachment_marking_enabled', (
                select coalesce(value, 'absent') from public.retention_config
                 where key = 'retention_attachment_marking_enabled'),
            'retention_storage_orphan_cleanup_enabled', (
                select coalesce(value, 'absent') from public.retention_config
                 where key = 'retention_storage_orphan_cleanup_enabled'),
            'retention_storage_reference_model_verified', (
                select coalesce(value, 'absent') from public.retention_config
                 where key = 'retention_storage_reference_model_verified')
        ),

        'registry_total', (select count(*) from classified),

        'by_lifecycle_state', coalesce(
            (select jsonb_object_agg(s.lifecycle_state, s.n)
               from (select lifecycle_state, count(*) as n
                       from classified group by lifecycle_state) s),
            '{}'::jsonb),

        'by_object_class', coalesce(
            (select jsonb_object_agg(k.object_class, k.n)
               from (select object_class, count(*) as n
                       from classified group by object_class) k),
            '{}'::jsonb),

        -- All four buckets always appear, so a zero is visibly a zero rather than an absent key.
        'classification', jsonb_build_object(
            'candidate', (
                select count(*) from classified where classification = 'candidate'),
            'excluded_not_uploaded', (
                select count(*) from classified where classification = 'excluded_not_uploaded'),
            'excluded_unknown_class', (
                select count(*) from classified where classification = 'excluded_unknown_class'),
            'excluded_referenced', (
                select count(*) from classified where classification = 'excluded_referenced')
        ),

        'candidates', jsonb_build_object(
            'count', (select count(*) from classified where classification = 'candidate'),
            -- The authoritative number, straight from the P06-022 predicate rather than a copy of it.
            'predicate_count', (select count(*) from public.attachment_deletion_candidates()),
            'classification_agrees_with_predicate', (
                (select count(*) from classified where classification = 'candidate')
                = (select count(*) from public.attachment_deletion_candidates())),
            'by_bucket', coalesce(
                (select jsonb_object_agg(b.bucket_id, b.n)
                   from (select bucket_id, count(*) as n from classified
                          where classification = 'candidate' group by bucket_id) b),
                '{}'::jsonb),
            'by_object_class', coalesce(
                (select jsonb_object_agg(c.object_class, c.n)
                   from (select object_class, count(*) as n from classified
                          where classification = 'candidate' group by object_class) c),
                '{}'::jsonb),
            -- A count of affected accounts, never an account id.
            'distinct_owners', (
                select count(distinct owner_uuid) from classified
                 where classification = 'candidate' and owner_uuid is not null),
            'null_owner', (
                select count(*) from classified
                 where classification = 'candidate' and owner_uuid is null),
            'total_size_bytes', (
                select coalesce(sum(size_bytes), 0) from classified
                 where classification = 'candidate'),
            'oldest_state_changed_at', (
                select min(state_changed_at) from classified
                 where classification = 'candidate'),
            'newest_state_changed_at', (
                select max(state_changed_at) from classified
                 where classification = 'candidate')
        ),

        'references', jsonb_build_object(
            'total', (select count(*) from public.attachment_object_references),
            'distinct_objects', (
                select count(distinct object_id) from public.attachment_object_references)
        ),

        'already_marked', jsonb_build_object(
            'deletion_eligible', (
                select count(*) from public.attachment_objects
                 where lifecycle_state = 'deletion_eligible'),
            'deletion_queued', (
                select count(*) from public.attachment_objects
                 where lifecycle_state = 'deletion_queued'),
            'deletion_failed', (
                select count(*) from public.attachment_objects
                 where lifecycle_state = 'deletion_failed'),
            'deleted_confirmed', (
                select count(*) from public.attachment_objects
                 where lifecycle_state = 'deleted_confirmed'),
            'quarantined', (
                select count(*) from public.attachment_objects
                 where lifecycle_state = 'quarantined')
        ),

        -- The part the acceptance actually turns on: what enabling marking would and would not do.
        'if_marking_were_enabled_now', jsonb_build_object(
            'rows_transitioned_to_deletion_eligible', (
                select count(*) from classified where classification = 'candidate'),
            'rows_deleted',              0,
            'objects_queued_for_worker', 0,
            'objects_physically_deleted', 0,
            'bytes_erased',              0,
            'physical_deletion_reason',  'no_worker_exists_see_p06_024_and_p06_029',
            'grace_or_expiry_applied',   false,
            'grace_policy_status',       'open_adr_0070_decision_not_implemented',
            'storage_api_called',        false
        ),

        'not_visible_to_this_report', jsonb_build_object(
            'unregistered_catalog_objects', 'not_counted_see_p06_035',
            'physical_state_reconciliation', 'not_consulted_see_p06_034',
            'storage_objects_catalog',       'not_read',
            'message_content',               'not_read'
        )
    );
$$;

comment on function public.attachment_deletion_dry_run_report() is
    'P06-031 owner-visible dry-run report (ADR 0070 step 5: redacted dry-run counts). READ-ONLY and '
    'side-effect-free: contains no insert, update or delete, marks nothing (P06-023), queues nothing, '
    'deletes nothing (P06-024/P06-029), reads no storage.objects row and calls no Storage API. '
    'Classifies every attachment_objects row into candidate / excluded_not_uploaded / '
    'excluded_unknown_class / excluded_referenced using the same three conditions in the same order '
    'as attachment_deletion_candidates(), then cross-checks its own candidate count against that '
    'predicate and reports classification_agrees_with_predicate, so the report cannot silently drift '
    'from the primitive it describes. REDACTED: aggregates, coarse categories (bucket id, object '
    'class, lifecycle state), two timestamps and a distinct-owner COUNT only — never an object_path, '
    'an owner_uuid value, a content_type, a reference id, content or key material; a per-object '
    'inventory is the separately reviewed P06-035 artifact. States plainly that objects_physically_'
    'deleted would be 0 because no worker exists, and that no grace/expiry policy is applied because '
    'that is an open ADR 0070 decision. Blind spots are named in the output rather than implied away: '
    'unregistered historical catalog objects (P06-035) and physical_state reconciliation (P06-034) '
    'are not visible from the registry. service_role only; deploying this function changes no '
    'behaviour because nothing calls it and no knob is touched.';

revoke execute on function public.attachment_deletion_dry_run_report() from public, anon, authenticated;
grant execute on function public.attachment_deletion_dry_run_report() to service_role;
