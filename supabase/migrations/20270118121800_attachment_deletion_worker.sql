-- Copyright MetoChat contributors.
-- P06-024: the authorized server-only worker that deletes queued attachment objects through the
-- Supabase Storage API — the SQL half (claim, outcome capture, dispatch).
--
-- ADR 0070 step 4: "An authorized server-only worker leases queued work and invokes the Supabase
-- Storage API, never direct SQL against `storage.objects`. Credentials never reach clients or logs.
-- Capture each object's API outcome individually; ambiguous, partial, unauthorized or failed
-- responses are not success. Keep the registry and queue identity durable until physical deletion is
-- confirmed under the documented Storage API semantics."
--
-- The box's acceptance is narrow and this file stays inside it: **service credentials remain
-- server-only and every result is checked.**
--
-- OWNER SCOPE DECISIONS RECORDED BEFORE WRITING (2026-11-09, project wflcfgmqwymgqnuuxwqc):
--   * `registry_only` — this worker drains the REGISTRY queue (`attachment_objects` rows in
--     `deletion_eligible`, claimed into `deletion_queued`). It does NOT drain
--     `storage_deletion_journal`, whose 24 rows stay `physical_state = 'unknown'`. The journal is
--     INC-002 containment under ADR 0081 and is a separate decision; nothing here reads or writes it.
--   * `throwaway_fixture` — the live Storage API semantics (success and not-found) are observed on a
--     fixture the owner uploads for the probe, never on real user data.
--
-- WHAT THIS FILE DOES (four additive things, nothing else):
--   1. Adds ONE fail-closed config key, `retention_attachment_worker_enabled`, shipped as 'false', by
--      extending `retention_config_key_check` from 4 allowed keys to 5. A strict superset: no existing
--      row can violate the new constraint.
--   2. Creates `public.claim_queued_attachment_deletions(p_batch_limit integer default 200)` — the
--      LEASE. Under a row lock it transitions `deletion_eligible` → `deletion_queued`, re-verifying
--      every condition at the boundary, and returns the claimed identity (id, bucket, path,
--      generation, size) to the worker. It claims nothing while the knob is closed.
--   3. Creates `public.record_attachment_deletion_outcome(p_object_id uuid, p_outcome text,
--      p_http_status integer)` — the per-object result capture. `confirmed` advances
--      `physical_state` AND completes the lifecycle to `deleted_confirmed`; `missing` and `failed`
--      advance `physical_state` only and deliberately leave `lifecycle_state` alone (see below).
--   4. Creates `public.dispatch_attachment_deletion_worker()` — the pg_net invocation path, mirroring
--      `dispatch_data_export_job`, so the shared secret stays in Vault and never appears on a shell.
--
-- WHY ONE HTTP REQUEST PER OBJECT, AND NOT THE BULK ENDPOINT
--   The Storage API can delete many objects in one request, and that is exactly where "partial" comes
--   from. This worker never calls it: one object per request, one outcome per request, so a partial
--   result is structurally impossible rather than something the caller must remember to parse.
--   Handling bulk partial results per object is **P06-025** ("one successful deletion does not mark
--   the entire batch complete") and is not weakened or pre-empted here.
--
-- WHAT THIS FILE DELIBERATELY DOES NOT DO — each item is another box or an open owner decision, and
-- none may be inferred from this one:
--   * NO physical deletion happens in SQL. This file contains no `delete`, no write to
--     `storage.objects` and no Storage API call; erasure is the Edge Function's HTTP request. The
--     claim and outcome functions only move registry state.
--   * NO retry, NO backoff value, NO dead-letter state and NO lease expiry — **P06-027**. ADR 0070
--     lists "no numerical retry, retention or URL lifetime" as an open owner decision, so no number is
--     invented here. Consequence, stated plainly: if the worker crashes after claiming a batch, those
--     rows stay in `deletion_queued` and nothing reclaims them. That is stuck but SAFE (no double
--     delete, no silent loss, and `physical_state` still says the bytes are unaccounted for); making
--     failures both visible and non-looping is P06-027's acceptance.
--   * NO idempotency reconciliation beyond refusing a second outcome for a row that is no longer
--     `deletion_queued` — **P06-028** ("already deleted objects are reconciled without deleting a
--     different object's reference").
--   * NO decision about what `missing` or `failed` implies for `lifecycle_state`. 120800 records this
--     as an OPEN ADR 0070 permanent-failure decision and adds no cross-column constraint "so that the
--     decision is not smuggled in as a default"; this file keeps that promise. A `missing` object is
--     therefore NOT promoted to `deleted_confirmed`: the bytes were not observed being erased by this
--     call, and claiming otherwise is exactly the "unconditional claim that the intended generation
--     was erased" that ADR 0070 step 4 forbids.
--   * NO grace or expiry judgement. The claim consumes `deletion_eligible`, which only P06-023's
--     marking produces, and marking stays DISABLED pending the open ADR 0070 grace/expiry decision.
--     This file neither opens that knob nor duplicates its logic.
--   * NO pg_cron schedule and NO call from `retention_run()`. Production enablement is an open ADR
--     0070 owner decision and step 5 says to leave the retention containment closed until M06 evidence
--     and P06-056 approval, so nothing here makes the worker run by itself. It runs only when
--     something calls `dispatch_attachment_deletion_worker()` or invokes the function directly.
--   * NO journal drain, NO `physical_state` reconciliation of objects whose bytes were never
--     accounted for (**P06-034**), and NO inventory of unregistered catalog objects (**P06-035**).
--   * NO new column. 120400 and 120800 already added exactly the columns this worker needs
--     (`physical_state`, `physical_checked_at`, `deletion_confirmed_at`) with exactly the vocabulary
--     (`unknown`/`confirmed`/`missing`/`failed`) and the note "only the future P06 worker may advance
--     this", so this file invents no schema.
--
-- THE IDENTITY GUARANTEE IS WEAKER THAN ADR 0070 STEP 3 ASKS, AND THAT IS RECORDED NOT HIDDEN.
--   Step 3 requires that "the object generation still matches" when an object is claimed, and 120500
--   warns "no worker may be enabled on a guessed format". This file guesses nothing and matches
--   nothing, and the reason is now measured rather than assumed:
--     * `attachment_objects.object_generation` is NULL on **all 23** live registry rows — the column is
--       unfilled, so there is nothing to match against.
--     * The deployed representation itself WAS measured read-only on 2026-11-09: `storage.objects.version`
--       is `text`, non-null on **37 of 37** live catalog rows, **37 distinct**, and exactly **36
--       characters matching the UUID pattern on every row** — while all five buckets report
--       `versioning_status = 'DISABLED'` and no `lifecycle_configuration`. So a per-object generation
--       token does exist in the deployed Storage API even without bucket versioning, and ADR 0070's
--       open item "the deployed Storage API representation is verified" now has evidence behind it.
--     * But it is NOT universal: `storage_deletion_journal.object_version` is NULL on **all 24** rows,
--       and those rows were written by this repository's only journal INSERT — inside
--       `record_storage_object_deletion()`, i.e. by the trigger, from `old.version`. Objects deleted
--       earlier therefore carried no version at all. A generation match cannot be assumed for rows
--       registered before the platform populated it, which is precisely why matching is not implemented
--       on a sample of 37.
--     * Populating `object_generation` at registration time is not this box's job and cannot be done
--       from here: reading `storage.objects` is forbidden to the worker by step 4 ("never direct SQL
--       against `storage.objects`"), and P06-031's report function was verified `body_reads_catalog =
--       false` on that reading. Filling the column belongs to registration/reconciliation (P06-034), and
--       verifying an object's generation through a Storage API info call would be a new, unobserved
--       primitive that this file refuses to invent.
--   What this worker verifies instead, at the claim boundary and again at the outcome boundary: the row
--   is still in the expected `lifecycle_state`, its `object_class` is still known, it still has zero
--   references, and the bucket/path it deletes are the ones the claim returned rather than re-derived —
--   and the Edge Function additionally refuses any path whose segments could address a different object
--   (a `..` segment would be normalized by the URL parser into ANOTHER bucket). The path-reuse hazard of
--   ADR 0070:68 is closed structurally rather than by generation: `attachment_objects_bucket_path_key`
--   is unique and registry rows are never deleted, so a path cannot be reused while a claim is pending.
--   Every response carries `generation_verified: false`, so no `confirmed` can later be read as
--   generation-verified.
--
-- CREDENTIAL HYGIENE (half of the acceptance, enforced here and in the Edge Function): the
-- `service_role` key is read from the function environment only, is used only in request headers, and
-- is never written to a log, a response body or a database column. EXECUTE on all three functions is
-- revoked from public/anon/authenticated and granted to service_role, the same shape as the P06-022
-- predicate and the P06-023 marking step, so no client can claim work or record an outcome.
--
-- VALIDATION STATUS: SYNTAX-PARSED, NEVER EXECUTED. The Edge Function half cannot be run in the
-- development sandbox at all (no Deno, and no network path to the Supabase Storage API), so its real
-- DELETE semantics — in particular which status a not-found returns — are UNOBSERVED. The outcome
-- classifier is written so that a wrong guess is safe: only an explicit 2xx maps to `confirmed`, and
-- every other response, including an unrecognised not-found, maps to `missing` or `failed`, i.e. to
-- "not erased". No byte is deleted by applying this file.
--
-- BASE-N, read-only, live (2026-11-09, project wflcfgmqwymgqnuuxwqc, ledger 91 head 20270118121700):
--   registry 23 rows, all `lifecycle_state = 'uploaded'`; deletion_eligible 0; deletion_queued 0;
--   `object_generation` set on 0 rows; `physical_state <> 'unknown'` on 0 rows; references 23;
--   predicate candidates 0; storage_deletion_journal 24 rows, ALL `physical_state = 'unknown'`, all
--   with `object_version` NULL, all with `owner_uuid` NULL, none matching a registry row, and **0 of
--   the 24 paths present in `storage.objects`** (so no journal path has been reused — ADR 0070:68);
--   `storage.objects` 37 rows of which 19 have no registry row; retention_config 4 keys with
--   retention_attachment_marking_enabled = 'false'; retention_run_log 19 rows; messages 370;
--   message_tombstones 0; `service_role` bypassrls = true, superuser = false; Vault holds exactly
--   `notification_push_secret` and `notification_push_url`; pg_net and pg_cron both installed.
--   Storage buckets (5): avatars 4 objects public 2 MiB jpeg|png|webp; chat-media 13 private 50 MiB
--   image/*|video/*|audio/*|application/*|text/*; dsar-exports 0 private 100 MiB zip|json;
--   link-previews 4 public 2 MiB jpeg|png|webp|gif; sticker-library 16 private 5 MiB png|webp|gif.
--   ALL FIVE report `versioning_status = 'DISABLED'`, no `lifecycle_configuration`, and every one of
--   the 37 catalog rows has a distinct 36-character UUID-shaped `version` — see the identity section
--   above, because that measurement is what makes refusing to guess a format a decision rather than an
--   omission. The `chat-media` allow-list is why the verification fixture may be an
--   `application/octet-stream` `.bin` file.

-- ---------------------------------------------------------------------------------------------
-- 1. The fail-closed worker knob
-- ---------------------------------------------------------------------------------------------

alter table public.retention_config
    drop constraint if exists retention_config_key_check;

alter table public.retention_config
    add constraint retention_config_key_check
    check (key in (
        'retention_tombstone_ttl_days',
        'retention_storage_orphan_cleanup_enabled',
        'retention_storage_reference_model_verified',
        'retention_attachment_marking_enabled',
        'retention_attachment_worker_enabled'
    ));

-- Shipped CLOSED, and inserted rather than merely allowed: the read is `is distinct from 'true'`, so a
-- missing row would also be closed, but an explicit row makes the state visible to the owner and gives
-- the enablement step (an owner action — ADR 0070 lists production enablement as an open decision,
-- and P06-030 keeps the P00 safety guard closed until the whole path is validated) something to update.
insert into public.retention_config (key, value, updated_by)
values ('retention_attachment_worker_enabled', 'false', null)
on conflict (key) do update
    set value = 'false',
        updated_at = now(),
        updated_by = null;

comment on constraint retention_config_key_check on public.retention_config is
    'Allowed retention keys, including the closed Storage reference-model verification gate, the '
    'P06-023 attachment-marking knob and the P06-024 attachment-deletion worker knob. Both attachment '
    'knobs ship closed: the worker knob alone cannot erase anything, because it only consumes '
    '`deletion_eligible` rows and only the marking knob produces those.';

comment on column public.retention_config.value is
    'Text value of the key. Boolean gates are read as `is distinct from ''true''`, so a missing row, '
    'NULL or any other string all mean CLOSED. Opening one is an owner action requiring its own '
    'explicit approval (ADR 0070: production enablement is an open decision).';

-- ---------------------------------------------------------------------------------------------
-- 2. The lease: deletion_eligible -> deletion_queued, under lock, knob-gated
-- ---------------------------------------------------------------------------------------------

create or replace function public.claim_queued_attachment_deletions(
    p_batch_limit integer default 200
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_limit                 integer;
    v_enabled               text;
    v_row                   record;
    v_state                 text;
    v_class                 text;
    v_examined              integer := 0;
    v_claimed               integer := 0;
    v_skipped_referenced    integer := 0;
    v_skipped_state_changed integer := 0;
    v_skipped_missing       integer := 0;
    v_skipped_unknown_class integer := 0;
    v_rows                  integer;
    v_claims                jsonb   := '[]'::jsonb;
    -- Separate from the cursor record: `v_row` is the loop variable and a jsonb object cannot be
    -- assigned into it and then concatenated onto an array.
    v_claim                 jsonb;
begin
    v_limit := coalesce(p_batch_limit, 200);
    if v_limit < 1 or v_limit > 5000 then
        raise exception 'claim_queued_attachment_deletions: p_batch_limit must be between 1 and 5000';
    end if;

    select value into v_enabled
    from public.retention_config
    where key = 'retention_attachment_worker_enabled';

    -- CLOSED unless explicitly 'true'. A missing row, NULL or any other string means closed, so the
    -- worker claims nothing until an owner opens this on purpose.
    if v_enabled is distinct from 'true' then
        return jsonb_build_object(
            'worker_enabled',          false,
            'batch_limit',             v_limit,
            'examined',                0,
            'claimed',                 0,
            'claims',                  '[]'::jsonb,
            'skipped_referenced',      0,
            'skipped_state_changed',   0,
            'skipped_unknown_class',   0,
            'skipped_missing',         0,
            'storage_objects_written', 0,
            'storage_api_called',      false,
            'rows_deleted',            0,
            'reason',                  'knob_closed'
        );
    end if;

    -- The input set is exactly what P06-023's marking produces. The partial index
    -- `attachment_objects_state_idx` covers this predicate. Oldest claim first, so a starved row
    -- cannot be passed over indefinitely by a busy queue.
    for v_row in
        select o.id
        from public.attachment_objects o
        where o.lifecycle_state = 'deletion_eligible'
        order by o.state_changed_at, o.id
        limit v_limit
    loop
        v_examined := v_examined + 1;

        -- Lock the row. A concurrent `attach_object_reference` INSERT takes FOR KEY SHARE through the
        -- foreign key, which conflicts with FOR UPDATE, so a reference attach waits for this
        -- transaction instead of racing it (ADR 0070 step 3: claiming an object for deletion must
        -- prevent concurrent new references to it).
        select o.lifecycle_state, o.object_class into v_state, v_class
        from public.attachment_objects o
        where o.id = v_row.id
        for update;

        if not found then
            v_skipped_missing := v_skipped_missing + 1;
            continue;
        end if;

        -- 120700's capture guards already refuse to attach a reference to a row in a deletable state,
        -- so this should be unreachable. It is re-checked anyway: a claim that turned out to be
        -- referenced must be reported, never deleted.
        if exists (select 1 from public.attachment_object_references r where r.object_id = v_row.id) then
            v_skipped_referenced := v_skipped_referenced + 1;
            continue;
        end if;

        if v_state is distinct from 'deletion_eligible' then
            v_skipped_state_changed := v_skipped_state_changed + 1;
            continue;
        end if;

        -- Unknown and incomplete migrations fail closed (ADR 0070 step 3). Marking already refuses
        -- `unknown`, so this is defence in depth rather than an expected branch.
        if v_class is null or v_class = 'unknown' then
            v_skipped_unknown_class := v_skipped_unknown_class + 1;
            continue;
        end if;

        -- The guard is repeated in the UPDATE so a lost race writes zero rows rather than overwriting
        -- the winner. `deletion_confirmed_at` is untouched: the CHECK ties it to `deleted_confirmed`
        -- only, and a claim is not a confirmation.
        update public.attachment_objects
           set lifecycle_state = 'deletion_queued',
               state_changed_at = now()
         where id = v_row.id
           and lifecycle_state = 'deletion_eligible'
           and object_class <> 'unknown'
           and deletion_confirmed_at is null;

        get diagnostics v_rows = row_count;
        if v_rows = 1 then
            v_claimed := v_claimed + 1;
            -- The identity the worker must delete, read from this row rather than re-derived by the
            -- caller. `object_generation` is returned as-is and is NULL on every live row today; the
            -- worker reports that it could not verify it rather than guessing a format.
            select jsonb_build_object(
                       'id',               o.id,
                       'bucket_id',        o.bucket_id,
                       'object_path',      o.object_path,
                       'object_generation', o.object_generation,
                       'object_class',     o.object_class,
                       'size_bytes',       o.size_bytes
                   )
              into v_claim
              from public.attachment_objects o
              where o.id = v_row.id;
            v_claims := v_claims || v_claim;
        else
            v_skipped_state_changed := v_skipped_state_changed + 1;
        end if;
    end loop;

    -- Nothing here touched bytes or catalog metadata: no storage.objects read or write, no Storage API
    -- call, no row deleted. A claim is a state transition that hands identity to the worker.
    return jsonb_build_object(
        'worker_enabled',          true,
        'batch_limit',             v_limit,
        'examined',                v_examined,
        'claimed',                 v_claimed,
        'claims',                  v_claims,
        'skipped_referenced',      v_skipped_referenced,
        'skipped_state_changed',   v_skipped_state_changed,
        'skipped_unknown_class',   v_skipped_unknown_class,
        'skipped_missing',         v_skipped_missing,
        'storage_objects_written', 0,
        'storage_api_called',      false,
        'rows_deleted',            0,
        'generation_verified',     false,
        'generation_reason',       'object_generation_unfilled_on_every_registry_row; the deployed representation was measured (storage.objects.version: text, 37/37 non-null, 37 distinct, 36-char UUID shape, versioning DISABLED) but is NULL on all 24 journal rows, so no format is assumed and no match is claimed — populating the column is P06-034, not this box'
    );
end;
$$;

comment on function public.claim_queued_attachment_deletions(integer) is
    'P06-024 lease. Transitions attachment_objects rows deletion_eligible -> deletion_queued under a '
    'row lock and returns the claimed identity (id, bucket_id, object_path, object_generation, '
    'object_class, size_bytes) to the server-only worker. Claims NOTHING while '
    'retention_attachment_worker_enabled is not exactly ''true''. Re-verifies lifecycle_state, '
    'object_class and zero references at the boundary, so a stale snapshot cannot claim a row that '
    'changed. Deletes nothing, writes no storage.objects row and calls no Storage API: erasure is the '
    'Edge Function''s HTTP request. Reports generation_verified = false because object_generation is '
    'NULL on every live row and no format is guessed (ADR 0070: no worker may be enabled on a guessed '
    'format). There is NO lease expiry: a worker that crashes after claiming leaves rows in '
    'deletion_queued until P06-027 adds bounded retry and a dead-letter state, which is stuck but '
    'safe. service_role only.';

revoke execute on function public.claim_queued_attachment_deletions(integer)
    from public, anon, authenticated;
grant execute on function public.claim_queued_attachment_deletions(integer) to service_role;

-- ---------------------------------------------------------------------------------------------
-- 3. Per-object outcome capture: the "every result is checked" half of the acceptance
-- ---------------------------------------------------------------------------------------------

create or replace function public.record_attachment_deletion_outcome(
    p_object_id   uuid,
    p_outcome     text,
    p_http_status integer
) returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_state        text;
    v_physical     text;
    v_rows         integer;
    v_new_lifecycle text;
begin
    if p_object_id is null then
        raise exception 'record_attachment_deletion_outcome: p_object_id must not be null';
    end if;

    -- Fail closed on an outcome this schema has no vocabulary for. The four values are the ones
    -- 120400 and 120800 already established; 'unknown' is NOT accepted here, because recording an
    -- outcome is the act of moving away from unknown.
    if p_outcome is null or p_outcome not in ('confirmed', 'missing', 'failed') then
        raise exception
            'record_attachment_deletion_outcome: p_outcome must be one of confirmed, missing, failed';
    end if;

    select o.lifecycle_state, o.physical_state into v_state, v_physical
    from public.attachment_objects o
    where o.id = p_object_id
    for update;

    if not found then
        -- Not an error worth raising: the worker must be able to report it and move on. But it is
        -- never a success, and nothing is written.
        return jsonb_build_object(
            'recorded', false, 'reason', 'object_not_in_registry',
            'outcome', p_outcome, 'http_status', p_http_status
        );
    end if;

    -- Only a claimed row may record an outcome. This is also what makes a duplicate call inert: after
    -- a `confirmed` the row is `deleted_confirmed`, so a second report finds the wrong state and
    -- writes nothing. Full idempotency reconciliation is P06-028.
    if v_state is distinct from 'deletion_queued' then
        return jsonb_build_object(
            'recorded', false, 'reason', 'not_claimed',
            'lifecycle_state', v_state, 'physical_state', v_physical,
            'outcome', p_outcome, 'http_status', p_http_status
        );
    end if;

    -- `confirmed` is the ONLY outcome that completes the lifecycle, and it is the only one that may:
    -- the Storage API reported the physical object gone. The CHECK
    -- `attachment_objects_deleted_confirmed_check` ties `deleted_confirmed` to a non-null
    -- `deletion_confirmed_at`, so both are written together or neither is.
    --
    -- `missing` and `failed` advance `physical_state` ONLY. What they imply for `lifecycle_state` is
    -- ADR 0070's open permanent-failure decision, which 120800 deliberately left undecided and
    -- unconstrained "so that the decision is not smuggled in as a default". Promoting a `missing`
    -- object to `deleted_confirmed` would be the unconditional erasure claim ADR 0070 step 4 forbids:
    -- this call did not observe bytes being erased. The row therefore stays `deletion_queued` with an
    -- honest physical_state, visible to the owner and to P06-027.
    v_new_lifecycle := case when p_outcome = 'confirmed' then 'deleted_confirmed' else null end;

    update public.attachment_objects
       set physical_state       = p_outcome,
           physical_checked_at  = now(),
           lifecycle_state      = coalesce(v_new_lifecycle, lifecycle_state),
           state_changed_at     = case when v_new_lifecycle is null
                                       then state_changed_at else now() end,
           deletion_confirmed_at = case when v_new_lifecycle is null
                                        then deletion_confirmed_at else now() end
     where id = p_object_id
       and lifecycle_state = 'deletion_queued';

    get diagnostics v_rows = row_count;

    if v_rows <> 1 then
        -- Lost a race with a concurrent outcome report. Report it; never guess which one won.
        return jsonb_build_object(
            'recorded', false, 'reason', 'update_wrote_no_row',
            'outcome', p_outcome, 'http_status', p_http_status
        );
    end if;

    -- No registry row is deleted here or anywhere in this file: 120500 defines erasure as a state
    -- transition ending in `deleted_confirmed`, and keeping the row is what makes a failed physical
    -- deletion impossible to hide behind lost metadata (the property P06-026 exists to guarantee).
    return jsonb_build_object(
        'recorded',              true,
        'object_id',             p_object_id,
        'outcome',               p_outcome,
        'http_status',           p_http_status,
        'physical_state',        p_outcome,
        'lifecycle_state',       coalesce(v_new_lifecycle, 'deletion_queued'),
        'lifecycle_transitioned', v_new_lifecycle is not null,
        'lifecycle_left_alone_reason',
            case when v_new_lifecycle is null
                 then 'missing_and_failed_lifecycle_implication_is_the_open_adr_0070_permanent_failure_decision'
                 else null end,
        'registry_row_deleted',  false,
        'storage_objects_written', 0
    );
end;
$$;

comment on function public.record_attachment_deletion_outcome(uuid, text, integer) is
    'P06-024 per-object result capture — the "every result is checked" half of the acceptance. Accepts '
    'only confirmed, missing or failed (the vocabulary 120400/120800 established) and raises on '
    'anything else, so an unrecognised Storage API response can never be recorded as a success. '
    'Refuses a row that is not in deletion_queued, which also makes a duplicate report inert. '
    '`confirmed` advances physical_state and completes the lifecycle to deleted_confirmed with '
    'deletion_confirmed_at, satisfying the CHECK that ties the two. `missing` and `failed` advance '
    'physical_state ONLY and leave lifecycle_state at deletion_queued, because what they imply for the '
    'lifecycle is ADR 0070''s OPEN permanent-failure decision that 120800 deliberately left '
    'unconstrained; promoting a not-found object to deleted_confirmed would be the unconditional '
    'erasure claim step 4 forbids. Deletes no registry row and writes no storage.objects row. '
    'service_role only.';

revoke execute on function public.record_attachment_deletion_outcome(uuid, text, integer)
    from public, anon, authenticated;
grant execute on function public.record_attachment_deletion_outcome(uuid, text, integer) to service_role;

-- ---------------------------------------------------------------------------------------------
-- 4. The dispatch path: pg_net, with the secret kept in Vault
-- ---------------------------------------------------------------------------------------------

create or replace function public.dispatch_attachment_deletion_worker()
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_endpoint text;
    v_push_endpoint text;
    v_secret   text;
begin
    select decrypted_secret into v_endpoint
    from vault.decrypted_secrets
    where name = 'attachment_deletion_worker_url';

    -- Same fallback as `dispatch_data_export_job`: derive the sibling function URL from the push
    -- endpoint, so a project that already configured push needs only the new secret.
    if v_endpoint is null then
        select decrypted_secret into v_push_endpoint
        from vault.decrypted_secrets
        where name = 'notification_push_url';

        if v_push_endpoint is not null then
            v_endpoint := regexp_replace(v_push_endpoint, '/send-push/?$', '/delete-queued-attachments');
        end if;
    end if;

    select decrypted_secret into v_secret
    from vault.decrypted_secrets
    where name = 'attachment_deletion_worker_secret';

    if v_endpoint is null or v_secret is null then
        -- A warning, not an exception: a project without these secrets simply has no worker, and
        -- raising would turn an unconfigured optional path into an outage for whatever called it.
        raise warning
            'p06-024: attachment_deletion_worker_url / attachment_deletion_worker_secret are missing '
            'in Vault; the attachment deletion worker was not dispatched';
        return jsonb_build_object(
            'dispatched', false,
            'reason',     'vault_secrets_missing',
            'endpoint_configured', v_endpoint is not null,
            'secret_configured',   v_secret is not null
        );
    end if;

    -- Asynchronous (pg_net queue); the answer lands in `net._http_response`. The secret travels in a
    -- header and is never written to a log, a table or this return value.
    perform net.http_post(
        url     := v_endpoint,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-metochat-attachment-deletion-secret', v_secret
        ),
        body    := jsonb_build_object('source', 'dispatch_attachment_deletion_worker')
    );

    return jsonb_build_object(
        'dispatched', true,
        'reason',     'queued_via_pg_net',
        'endpoint_configured', true,
        'secret_configured',   true
    );
end;
$$;

comment on function public.dispatch_attachment_deletion_worker() is
    'P06-024 invocation path for the delete-queued-attachments Edge Function, mirroring '
    'dispatch_data_export_job: reads attachment_deletion_worker_url (falling back to deriving the '
    'sibling of notification_push_url) and attachment_deletion_worker_secret from Vault, then queues '
    'one asynchronous pg_net POST. The shared secret stays in Vault, so it never appears on a shell or '
    'in a client. Adds NO pg_cron schedule and is NOT called by retention_run(): production '
    'enablement is an open ADR 0070 owner decision, so nothing makes the worker run by itself. '
    'Returns whether it dispatched; it never returns the secret or the endpoint. A missing secret is a '
    'warning and a false result, not an exception. service_role only.';

revoke execute on function public.dispatch_attachment_deletion_worker()
    from public, anon, authenticated;
grant execute on function public.dispatch_attachment_deletion_worker() to service_role;
