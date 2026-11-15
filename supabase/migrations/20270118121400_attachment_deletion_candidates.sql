-- Copyright MetoChat contributors.
-- =============================================================================================
-- P06-022: registry-backed attachment deletion-candidate predicate (ADR 0070 §"Proposed lifecycle"
-- step 3, the eligibility rule, reduced to its structural policy-free core). Additive, read-only,
-- never executed by this file.
--
-- PROBLEM
--   The original retention orphan sweep (20261108120000_retention_job.sql step 3c) inferred that a
--   `chat-media` object was an orphan from a PARTIAL reference set: it deleted any storage.objects row
--   in bucket `chat-media` with no `message_attachments.storage_path`/`thumbnail_path` row and no
--   `sticker_pack_items.storage_path` row. That predicate is wrong in both directions:
--     * it MISSES live references it never consults -- sealed E2EE message media and conversation
--       group photos are not represented by `message_attachments`/`sticker_pack_items` at all (ADR
--       0070 §Context; INC-002), so a still-used object could be deleted; and
--     * it reads "no relational row" as "unreferenced", when a missing row may equally mean "the
--       referencing row was already deleted" (20270118120500 header) -- the exact ambiguity the
--       registry exists to remove.
--   20270118120300 (P00-032 containment) already REMOVED that sweep from the live `retention_run()`
--   and forced `retention_storage_orphan_cleanup_enabled` to `'false'`, so nothing is deleted today;
--   but its note requires P06 to "replace this function with a registry-backed queue and Storage API
--   deletion worker before any Storage orphan sweep is re-enabled". This file is the first, smallest
--   piece of that replacement: the CANDIDATE PREDICATE, expressed against the registry and the
--   reference table instead of against whichever relational table happens to hold a path.
--
-- WHAT THIS DOES
--   Adds ONE read-only SECURITY DEFINER function, `attachment_deletion_candidates()`, returning the
--   registry objects that are deletion candidates under the registry/reference model:
--     * lifecycle_state = 'uploaded'  -- a complete object. Reserved/incomplete objects FAIL CLOSED
--                                       (ADR 0070 step 3 "incomplete ... fail closed") and belong to
--                                       sweep_expired_upload_reservations (20270118121100), not here;
--                                       the five deletable/held states (deletion_eligible,
--                                       deletion_queued, deletion_failed, deleted_confirmed,
--                                       quarantined) are already past candidacy, so 'uploaded' is the
--                                       only state that can become a candidate;
--     * object_class <> 'unknown'     -- historical/unclassifiable objects are quarantined, NEVER
--                                       candidates (ADR 0070 §"Proposed inventory"; 120500 class CHECK);
--     * NOT EXISTS a reference row    -- the registry/reference check that REPLACES the old
--                                       message_attachments/sticker_pack_items predicate: an object is
--                                       a candidate only when nothing legitimately uses it, because
--                                       "deleting the last reference is what makes an object a deletion
--                                       candidate" (20270118120600 table comment).
--   This is ADR 0070 step 3's "mark an object eligible only after all authoritative references are
--   absent", with the two policy clauses that step also lists (grace/expiry, generation match) held
--   back as open decisions (below). It satisfies the box acceptance -- "active message attachments and
--   group photos are never candidates while referenced" -- because a message_attachment / group_photo
--   object carrying ANY reference row (reference_class message_attachment, message_attachment_thumbnail,
--   conversation_group_photo, ...) is excluded by the NOT EXISTS; and a hidden message view is not a
--   reference removal (ADR 0070 §inventory "A hidden view is not deletion"), so hiding never makes an
--   object a candidate. The reference table is the sole authority: this predicate does not re-derive
--   references from message_attachments/conversations/profiles, which is the fragile per-caller
--   reconstruction INC-002 showed cannot be trusted.
--
-- WHAT THIS DOES NOT DO  (scope boundaries, fixed before writing)
--   * It MARKS nothing: no lifecycle_state transition, no deletion_eligible write, no queue/lease, no
--     row lock. Marking candidates transactionally under a lock is P06-023.
--   * It DELETES nothing -- no storage.objects row, no registry row, no reference row, no byte. It is
--     `stable` and side-effect-free. The physical worker (Supabase Storage API, never direct SQL) is
--     P06-024; removing the last direct storage.objects delete from retention is P06-029.
--   * It does NOT REWIRE retention_run(). The live retention_run() (20270118120300) has no sweep left
--     to replace; wiring this candidate set into a marked queue is P06-023, which will consume this
--     function. Applying this file therefore changes no runtime behaviour at all.
--   * It implements NO grace/expiry value and NO time filter. ADR 0070 §"Open decisions" leaves
--     expiry/grace an owner approval and states "no numerical retry, retention or URL lifetime is
--     implied here"; 20270118120500 deliberately stores no expiry/grace number. A grace period is also
--     not derivable from this schema (reference rows are deleted, not tombstoned, so "time since the
--     last reference left" does not exist to measure) -- it is P06-023's marking concern, gated on the
--     open owner policy, and is not smuggled in here. `state_changed_at` is returned as the object's
--     last lifecycle-transition time (an ordering hint), NOT as a grace anchor.
--   * It does NOT consult object_generation (its Storage version format is unverified against the
--     deployed API; 120500 leaves it nullable and ADR 0070 step 3's generation match is a
--     worker-enablement concern, P06-024) and does NOT consult physical_state/physical_checked_at
--     (added by 20270118120800; ADR 0070 leaves what a missing/failed physical state implies for
--     lifecycle an open decision, and reconciling a registry row whose bytes are already gone is
--     P06-034). Physical existence is the worker's/reconciliation's question, downstream of candidacy.
--   * It does NOT make the 13 unregistered chat-media orphans candidates: they have NO registry row,
--     and this predicate iterates attachment_objects, so an object that was never registered is simply
--     never seen. Historical objects not safely backfillable are P06-035's separately-reviewed
--     inventory (ADR 0081:69), never auto-deleted here.
--   * It is FAIL-SAFE on stale references: a reference row whose subject row is already gone (e.g. a
--     deletion that happened while the capture gate was closed) still excludes the object, so the object
--     is retained rather than deleted. Reconciling such stale references is P06-034, not this predicate.
--   * It does NOT fix the three INC-002 erasure paths (delete_account / reconcile_user_data_export_jobs
--     / purge_expired_link_previews keep their direct-SQL catalog deletions until P06-036/P06-038/
--     P06-061). SR-21 stays unmet and ADR 0070 stays Proposed. Nothing here can erase a byte.
--
-- WHY READ-ONLY AND SERVICE_ROLE-ONLY
--   The predicate exposes object lifecycle metadata (bucket, path, owner subject, class) that is
--   server-side data, not client-readable. Like the registry, the references and sweep_expired_upload_
--   reservations, EXECUTE is revoked from public/anon/authenticated and granted only to service_role, so
--   the only callers are the server-side P06-023 marking function and owner-run verification; no client
--   role can enumerate candidates. `security definer` + `set search_path = ''` match every other P06
--   primitive: the read runs as the postgres owner with no ambient search_path, and the two tables
--   (which have no client grants) are reachable only through this audited function.
--
-- PRIVACY
--   No message content, plaintext, content key, access token or signed URL is read or returned. Paths,
--   buckets, class and owner subject are metadata; per ADR 0070 they are still not to be exported into
--   client-visible logs by later work. The function logs nothing and raises nothing on the empty set.
--
-- VALIDATION STATUS: WRITTEN, NOT EXECUTED ANYWHERE. This is the additive "expand" step of ADR 0070's
--   rollout order: it creates one new function and modifies NO existing table, function, trigger, policy
--   or grant, so applying it cannot change current behaviour (retention_run still sweeps nothing) and
--   reverting it cannot orphan data. Applying it is a separate owner action requiring its own explicit
--   approval; the agent deploys nothing. Acceptance is verified by probe J (docs/qa/p06-isolated-
--   verification-runbook.md), designed and pre-registered but NOT run here -- it writes fixtures, so it
--   needs its own explicit owner approval. On the live project the predicate currently returns ZERO
--   rows: all 23 registry objects (avatar 2, dsar_export 1, sticker 20) are `uploaded` and every one is
--   referenced (0 unreferenced), so none is a candidate -- the safe state this box must preserve.
--
-- NOTE FOR DEPLOYMENT: the Stage A scripts (tools/apply-dev-stage-a.sh, tools/setup-dev-environment.sh)
--   are RETIRED / N/A by owner decision 2026-11-10 (the second dev project was deleted; both refuse to
--   run), so their EXPECTED_TOTAL is historical and is deliberately NOT bumped here. The deploy path is
--   `supabase db push` against wflcfgmqwymgqnuuxwqc per docs/qa/p06-isolated-verification-runbook.md §2
--   (owner-run), which lists this file when the owner approves applying it.
-- =============================================================================================

create or replace function public.attachment_deletion_candidates()
returns table (
    id                uuid,
    bucket_id         text,
    object_path       text,
    object_generation text,
    object_class      text,
    owner_uuid        uuid,
    lifecycle_state   text,
    state_changed_at  timestamptz
)
language sql
stable
security definer
set search_path = ''
as $$
    select o.id,
           o.bucket_id,
           o.object_path,
           o.object_generation,
           o.object_class,
           o.owner_uuid,
           o.lifecycle_state,
           o.state_changed_at
    from public.attachment_objects o
    where o.lifecycle_state = 'uploaded'
      and o.object_class <> 'unknown'
      and not exists (
            select 1
            from public.attachment_object_references r
            where r.object_id = o.id
          )
    order by o.state_changed_at asc, o.id asc;
$$;

comment on function public.attachment_deletion_candidates() is
    'P06-022 registry-backed deletion-candidate predicate (ADR 0070 step 3, structural core). Replaces '
    'the original retention orphan sweep''s partial message_attachments/sticker_pack_items check with a '
    'registry lifecycle + reference check: returns uploaded, known-class registry objects that have NO '
    'reference row, so an active message attachment or group photo is never a candidate while '
    'referenced. READ-ONLY and side-effect-free: marks nothing (P06-023), deletes nothing '
    '(P06-024/P06-029), implements no grace/expiry (an open ADR 0070 decision), consults no '
    'object_generation or physical_state (P06-024/P06-034), and never sees unregistered historical '
    'orphans (P06-035). Fail-safe on stale references. service_role only; stores no content or key.';

revoke execute on function public.attachment_deletion_candidates() from public, anon, authenticated;
grant execute on function public.attachment_deletion_candidates() to service_role;

notify pgrst, 'reload schema';
