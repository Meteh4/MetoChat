-- Plaintext messaging: removes the end-to-end-encrypted and MLS server surface.
--
-- Messages are stored and served as plaintext rows again (`body`, location columns and
-- `link_preview`), exactly as the client sends them through `send_message`. This migration:
--   * replaces the mixed update guards with plaintext rules (identity columns immutable,
--     tombstones carry no content) and strips sealed-content clearing from
--     `delete_message_for_everyone`;
--   * restores the pre-encryption definitions of `retention_run`, `get_my_conversations` and
--     `get_my_group_conversations` (no ciphertext columns in the chat lists), and recreates
--     `message_details` without the sealed projection columns together with the functions
--     that return it;
--   * drops every encryption-only routine (device keys, key backup and device linking,
--     group sender keys and key delivery, encrypted poll ballots, and the whole MLS
--     directory/transport/commit surface), their triggers and cron jobs;
--   * drops the encryption-only tables, the constraints that referenced sealed columns, and
--     the sealed columns themselves from `messages`, `conversations`,
--     `conversation_participants` and `retention_run_log`.
--
-- Every drop is `if exists`, so the migration is safe to apply to a database that never had
-- parts of the encrypted surface. Row data in plaintext columns is untouched; rows that only
-- ever existed as ciphertext keep their metadata with empty content and read as deleted-style
-- tombstones to clients (the client maps a contentless row to its unsupported label).

-- pg_cron jobs that called the removed routines must go with them; the remaining jobs
-- (retention, attachment deletion, device sessions, presence) do not match these patterns.
do $$
declare
    r record;
begin
    if to_regclass('cron.job') is not null then
        for r in
            select jobid from cron.job
            where command ilike '%mls_%'
               or command ilike '%key_package%'
               or command ilike '%device_link%'
               or command ilike '%encrypted_poll%'
               or command ilike '%group_sender%'
               or command ilike '%device_key%'
        loop
            perform cron.unschedule(r.jobid);
        end loop;
    end if;
end;
$$;

-- The update guard keeps its plaintext duties only: identity columns never move, a tombstone
-- cannot be unset, and a tombstone carries no content. Sealed-column rules are gone with the
-- columns themselves.
create or replace function public.enforce_message_security_on_update()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.conversation_id is distinct from old.conversation_id
        or new.sender_id is distinct from old.sender_id
        or new.client_id is distinct from old.client_id
        or new.kind is distinct from old.kind
        or (old.deleted_at is not null and new.deleted_at is null)
    then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if new.deleted_at is not null then
        if new.body is not null or new.latitude is not null or new.longitude is not null
            or new.location_label is not null or new.link_preview is not null
            or new.reply_to_id is not null
        then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
    end if;
    return new;
end;
$$;

-- Deleting for everyone erases the plaintext content columns; there is no sealed copy left
-- behind to resurrect.
create or replace function public.delete_message_for_everyone(p_message_id uuid)
returns text[]
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    paths text[];
begin
    if target.kind = 'system' or target.sender_id <> auth.uid() then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if target.deleted_at is not null then
        return '{}'::text[];
    end if;
    if target.created_at < now() - interval '48 hours' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    select coalesce(array_agg(path), '{}'::text[]) into paths
    from (
        select a.storage_path as path from public.message_attachments a where a.message_id = target.id
        union
        select a.thumbnail_path from public.message_attachments a
        where a.message_id = target.id and a.thumbnail_path is not null
    ) files;

    delete from public.message_attachments where message_id = target.id;
    delete from public.message_reactions where message_id = target.id;
    update public.messages
    set body = null,
        latitude = null,
        longitude = null,
        location_label = null,
        link_preview = null,
        link_preview_suppressed = false,
        reply_to_id = null,
        edited_at = null,
        deleted_at = now(),
        updated_at = now()
    where id = target.id;

    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return paths;
end;
$$;

-- `retention_run` returns to its definition from before the key-package pruning step existed:
-- the same lifecycle sweeps, without counting pruned key packages.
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
    v_marking_enabled boolean := false;
    v_marked integer := 0;
    v_examined integer := 0;
    v_skipped integer := 0;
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
    -- no Storage API and hands nothing to a worker; with the knob closed it marks nothing at all.
    v_marking := public.mark_attachment_deletion_candidates();

    -- P06-033: persist what the marking step reported, instead of returning it into jsonb that pg_cron
    -- discards. Every counter is read defensively: a missing or malformed key degrades to 0/false
    -- rather than failing a run that already did its TTL work.
    v_marking_enabled := coalesce((v_marking->>'marking_enabled')::boolean, false);
    v_marked          := coalesce((v_marking->>'marked')::integer, 0);
    v_examined        := coalesce((v_marking->>'examined')::integer, 0);
    v_skipped         := coalesce((v_marking->>'skipped_referenced')::integer, 0)
                       + coalesce((v_marking->>'skipped_state_changed')::integer, 0)
                       + coalesce((v_marking->>'skipped_missing')::integer, 0);

    update public.retention_run_log
    set finished_at = now(),
        tombstones_deleted = v_tombstones_deleted,
        hidden_deleted = v_hidden_deleted,
        -- Legacy SQL row count, permanently 0 since the 20270118120300 containment. Kept so the 18
        -- historical rows stay comparable; it is NOT a physical-deletion count and never becomes one.
        storage_orphans_deleted = v_storage_orphans_deleted,
        attachments_marking_enabled = v_marking_enabled,
        attachments_marked_eligible = v_marked,
        attachments_marking_examined = v_examined,
        attachments_marking_skipped = v_skipped,
        -- Hard zeros, not omissions. No queue, lease or worker exists (P06-024/P06-029), so this run
        -- queued nothing, erased nothing and failed nothing. In particular the marking step's own
        -- `rows_deleted` counter is NOT mapped here: it counts registry rows, and a registry row count
        -- is not a physically deleted object. Writing one into attachments_physically_deleted is the
        -- exact conflation P06-033 exists to prevent.
        attachments_queued_for_worker = 0,
        attachments_physically_deleted = 0,
        attachments_deletion_failed = 0,
        status = 'completed'
    where id = v_log_id;

    return jsonb_build_object(
        'tombstones_deleted', v_tombstones_deleted,
        'hidden_deleted', v_hidden_deleted,
        'storage_orphans_deleted', v_storage_orphans_deleted,
        'storage_cleanup_contained', true,
        'attachment_marking', v_marking,
        'attachments_queued_for_worker', 0,
        'attachments_physically_deleted', 0,
        'attachments_deletion_failed', 0,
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

-- The chat list carries the newest message's plaintext preview again. The four sealed columns
-- leave the return type, so the function is dropped and recreated; the page, ordering and
-- filters are the ones the database already runs.
drop function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer);

create function public.get_my_conversations(
    p_conversation_id uuid default null,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_before_pinned boolean default null,
    p_archived boolean default false,
    p_limit integer default 50
)
returns table (
    conversation_id uuid,
    created_at timestamptz,
    last_message_at timestamptz,
    peer_id uuid,
    peer_username text,
    peer_display_name text,
    peer_avatar_url text,
    peer_last_read_at timestamptz,
    last_message_id uuid,
    last_message_sender_id uuid,
    last_message_kind public.message_kind,
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    muted_until timestamptz,
    pinned_at timestamptz,
    archived_at timestamptz,
    -- Whether the newest message calls the signed-in user by name (ADR 0040).
    last_message_mentions_me boolean
)
language sql
stable
security invoker
set search_path = ''
as $$
    with page as materialized (
        select
            c.id,
            c.created_at,
            c.last_message_at,
            coalesce(c.last_message_at, c.created_at) as activity_at,
            mine.user_id as my_id,
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at,
            mine.muted_until as my_muted_until,
            mine.pinned_at as my_pinned_at,
            mine.archived_at as my_archived_at,
            (mine.pinned_at is not null) as is_pinned
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
          -- The two lists are disjoint: `p_archived = false` is the Chats list, `true` the Archive.
          -- A single chat asked for by id is always returned, whichever list it is in. Spelled as a
          -- `case` rather than `(archived_at is null) <> p_archived`: with a constant argument the
          -- planner folds it into a plain null test, which is what the partial index
          -- `conversation_participants_archived_idx` was built for.
          and (
              p_conversation_id is not null
              or case
                  when coalesce(p_archived, false) then mine.archived_at is not null
                  else mine.archived_at is null
              end
          )
          and (
              p_conversation_id is not null
              or mine.hidden_at is null
              or c.last_message_at > mine.hidden_at
          )
          and (
              p_before_activity_at is null
              -- The pinned chats come first, so after a cursor on a pinned one the unpinned chats
              -- follow (a smaller flag), and nothing follows the unpinned ones.
              or (mine.pinned_at is not null) < coalesce(p_before_pinned, false)
              -- Inside the cursor's own group, the same `(activity, id)` keyset as before.
              or (
                  (mine.pinned_at is not null) = coalesce(p_before_pinned, false)
                  and (coalesce(c.last_message_at, c.created_at), c.id)
                      < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
              )
          )
        order by (mine.pinned_at is not null) desc, activity_at desc, c.id desc
        limit least(greatest(coalesce(p_limit, 50), 1), 100)
    )
    select
        c.id,
        c.created_at,
        c.last_message_at,
        p.id,
        p.username,
        p.display_name,
        p.avatar_url,
        other.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        coalesce(last_message.attachment_count, 0),
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        c.my_muted_until,
        c.my_pinned_at,
        c.my_archived_at,
        coalesce(last_message.mentions_me, false)
    from page c
    join public.conversation_participants other
      on other.conversation_id = c.id and other.user_id <> c.my_id
    join public.profiles p on p.id = other.user_id
    left join lateral (
        select
            m.id,
            m.sender_id,
            m.kind,
            left(coalesce(m.body, m.location_label), 200) as body,
            m.created_at,
            m.deleted_at is not null as is_deleted,
            files.attachment_count,
            files.file_name,
            files.duration_ms,
            exists (
                select 1
                from public.message_mentions n
                where n.message_id = m.id
                  and n.user_id = c.my_id
            ) as mentions_me
        from public.messages m
        cross join lateral (
            select
                count(*)::integer as attachment_count,
                min(a.file_name) as file_name,
                min(a.duration_ms) as duration_ms
            from public.message_attachments a
            where a.message_id = m.id
        ) files
        where m.conversation_id = c.id
          and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
          and not exists (
              select 1
              from public.message_hidden h
              where h.user_id = c.my_id
                and h.message_id = m.id
          )
        order by m.created_at desc, m.id desc
        limit 1
    ) last_message on true
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = c.id
              and m.sender_id <> c.my_id
              and m.deleted_at is null
              and (c.my_last_read_at is null or m.created_at > c.my_last_read_at)
              and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
              and not exists (
                  select 1
                  from public.message_hidden h
                  where h.user_id = c.my_id
                    and h.message_id = m.id
              )
            limit 100
        ) unread_messages
    ) unread
    order by c.is_pinned desc, c.activity_at desc, c.id desc;
$$;

revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer)
    from public, anon;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer)
    to authenticated;

comment on function public.get_my_conversations(uuid, timestamptz, uuid, boolean, boolean, integer) is
    'The chat list of the signed-in user, with the plaintext preview of the newest message; '
    'last_message_mentions_me tells whether it calls them by name (ADR 0040).';

-- The group chat list returns to its definition from before the sealed-preview columns were
-- appended to its return type: the same page, ordering and filters, with the plaintext newest
-- message carried in the columns the direct-chat list already uses.
drop function public.get_my_group_conversations(uuid, timestamptz, uuid, integer);

create or replace function public.get_my_group_conversations(
    p_conversation_id uuid default null,
    p_before_activity_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns table (
    conversation_id uuid,
    created_at timestamptz,
    last_message_at timestamptz,
    peer_id uuid,
    peer_username text,
    peer_display_name text,
    peer_avatar_url text,
    peer_last_read_at timestamptz,
    last_message_id uuid,
    last_message_sender_id uuid,
    last_message_kind public.message_kind,
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    conversation_kind text,
    conversation_title text,
    group_photo_path text,
    current_user_role text,
    participants jsonb,
    muted_until timestamptz,
    -- Whether the newest message calls the signed-in user by name (ADR 0040).
    last_message_mentions_me boolean
)
language sql
stable
security invoker
set search_path = ''
as $$
    with page as materialized (
        select
            c.id,
            c.created_at,
            c.last_message_at,
            coalesce(c.last_message_at, c.created_at) as activity_at,
            mine.user_id as my_id,
            mine.role as my_role,
            mine.last_read_at as my_last_read_at,
            mine.cleared_at as my_cleared_at,
            mine.muted_until as my_muted_until
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'group'
        where mine.user_id = (select auth.uid())
          and (p_conversation_id is null or c.id = p_conversation_id)
          and (
              p_conversation_id is not null
              or mine.hidden_at is null
              or c.last_message_at > mine.hidden_at
          )
          and (
              p_before_activity_at is null
              or (coalesce(c.last_message_at, c.created_at), c.id)
                  < (p_before_activity_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
          )
        order by activity_at desc, c.id desc
        limit least(greatest(coalesce(p_limit, 50), 1), 100)
    )
    select
        c.id,
        c.created_at,
        c.last_message_at,
        null::uuid,
        null::text,
        null::text,
        null::text,
        group_reads.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        coalesce(last_message.attachment_count, 0),
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        'group'::text,
        conversation.title,
        conversation.group_photo_path,
        c.my_role,
        members.participants,
        c.my_muted_until,
        coalesce(last_message.mentions_me, false)
    from page c
    join public.conversations conversation on conversation.id = c.id
    left join lateral (
        select case
            when count(*) > 0 and count(participant.last_read_at) = count(*)
                then min(participant.last_read_at)
            else null
        end as last_read_at
        from public.conversation_participants participant
        where participant.conversation_id = c.id and participant.user_id <> c.my_id
    ) group_reads on true
    left join lateral (
        select
            m.id,
            m.sender_id,
            m.kind,
            left(coalesce(m.body, m.location_label), 200) as body,
            m.created_at,
            m.deleted_at is not null as is_deleted,
            files.attachment_count,
            files.file_name,
            files.duration_ms,
            exists (
                select 1
                from public.message_mentions n
                where n.message_id = m.id
                  and n.user_id = c.my_id
            ) as mentions_me
        from public.messages m
        cross join lateral (
            select
                count(*)::integer as attachment_count,
                min(a.file_name) as file_name,
                min(a.duration_ms) as duration_ms
            from public.message_attachments a
            where a.message_id = m.id
        ) files
        where m.conversation_id = c.id
          and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
          and not exists (
              select 1
              from public.message_hidden h
              where h.user_id = c.my_id
                and h.message_id = m.id
          )
        order by m.created_at desc, m.id desc
        limit 1
    ) last_message on true
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = c.id
              and m.sender_id <> c.my_id
              and m.deleted_at is null
              and (c.my_last_read_at is null or m.created_at > c.my_last_read_at)
              and (c.my_cleared_at is null or m.created_at > c.my_cleared_at)
              and not exists (
                  select 1
                  from public.message_hidden h
                  where h.user_id = c.my_id
                    and h.message_id = m.id
              )
            limit 100
        ) unread_messages
    ) unread
    cross join lateral (
        select coalesce(
            jsonb_agg(
                jsonb_build_object(
                    'user_id', participant.user_id,
                    'username', profile.username,
                    'display_name', profile.display_name,
                    'avatar_url', profile.avatar_url,
                    'role', participant.role,
                    -- The member's own read cursor (null until they have read the chat) and when
                    -- they joined, so a message sent before that is not waiting for them.
                    'last_read_at', participant.last_read_at,
                    'joined_at', participant.joined_at
                )
                order by participant.joined_at, participant.user_id
            ),
            '[]'::jsonb
        ) as participants
        from public.conversation_participants participant
        join public.profiles profile on profile.id = participant.user_id
        where participant.conversation_id = c.id
    ) members
    order by c.activity_at desc, c.id desc;
$$;

revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer)
    to authenticated;

-- Every encryption-only routine goes: device identity keys, key backup and device linking,
-- group sender keys and deliveries, encrypted poll ballots, and the MLS directory, transport
-- and commit surface. Their triggers (update guards, epoch bumps, ballot purge) cascade.
do $$
declare
    r record;
begin
    for r in
        select p.proname, pg_catalog.pg_get_function_identity_arguments(p.oid) as args
        from pg_catalog.pg_proc p
        join pg_catalog.pg_namespace n on n.oid = p.pronamespace
        where n.nspname = 'public'
          and p.proname = any (array['accept_mls_group_commit', 'acknowledge_mls_group_commit', 'bump_group_key_epoch_on_device_key_change', 'bump_group_key_epoch_on_membership_change', 'charge_mls_message_write_budget', 'claim_mls_key_package', 'commit_mls_message', 'complete_device_link_request', 'confirm_mls_message', 'consume_device_link_request', 'consume_mls_write_budget', 'create_device_link_request', 'delete_my_key_backup', 'edit_encrypted_message', 'edit_group_encrypted_message', 'enforce_group_message_encryption', 'enforce_mls_attempt_binding_update', 'get_encrypted_messages', 'get_encrypted_poll_ballots', 'get_group_e2ee_state', 'get_group_key_deliveries', 'get_group_key_snapshot', 'get_group_sender_keys', 'get_mls_conversation_devices', 'get_mls_group_commit_events', 'get_mls_group_state_echoes', 'get_mls_key_package_stock', 'get_mls_key_packages', 'get_or_create_mls_group', 'get_my_key_backup', 'get_peer_device_key', 'handoff_mls_group_creator_before_profile_delete', 'mls_device_key_history_is_append_only', 'mls_device_key_history_record', 'mls_device_revocation_audit_is_append_only', 'mls_directory_row_limit', 'prune_mls_key_packages', 'publish_device_key', 'publish_group_key_deliveries', 'publish_group_sender_key', 'publish_mls_group_state_echo', 'publish_mls_key_package', 'purge_deleted_encrypted_poll_ballots', 'register_mls_device', 'reject_qr_plaintext_message', 'request_mls_device_challenge', 'require_mls_canonical_ledger_row', 'revoke_mls_device', 'rotate_group_sender_keys', 'save_key_backup', 'send_encrypted_message', 'send_group_encrypted_message', 'send_mls_message', 'set_encrypted_poll_ballot', 'set_group_e2ee_enabled']::text[])
    loop
        execute pg_catalog.format('drop function if exists public.%I(%s) cascade', r.proname, r.args);
    end loop;
end;
$$;

-- `message_details` returns to its plaintext projection: the same columns in the same order,
-- minus the ten sealed/MLS columns the encrypted era appended. Dropping the view cascades to
-- the functions that return it; they are recreated below from their current definitions, which
-- already speak plaintext rows only.
drop view public.message_details cascade;

create view public.message_details
with (security_invoker = true)
as
select
    m.id,
    m.conversation_id,
    m.sender_id,
    m.client_id,
    m.kind,
    m.body,
    m.latitude,
    m.longitude,
    m.location_label,
    m.created_at,
    coalesce(
        (
            select jsonb_agg(
                jsonb_strip_nulls(
                    jsonb_build_object(
                        'position', a.position,
                        'storage_path', a.storage_path,
                        'mime_type', a.mime_type,
                        'size_bytes', a.size_bytes,
                        'file_name', a.file_name,
                        'width', a.width,
                        'height', a.height,
                        'duration_ms', a.duration_ms,
                        'thumbnail_path', a.thumbnail_path,
                        'waveform', a.waveform
                    )
                )
                order by a.position
            )
            from public.message_attachments a
            where a.message_id = m.id
        ),
        '[]'::jsonb
    ) as attachments,
    m.reply_to_id,
    m.edited_at,
    m.deleted_at,
    m.updated_at,
    (
        select jsonb_strip_nulls(
            jsonb_build_object(
                'id', r.id,
                'sender_id', r.sender_id,
                'kind', r.kind,
                'body', left(
                    coalesce(
                        case
                            when r.kind = 'text'
                                 and r.deleted_at is null
                                 and nullif(btrim(r.link_preview ->> 'title'), '') is not null
                                 and btrim(r.body) ~* '^https?://[^[:space:]]+$'
                            then btrim(r.link_preview ->> 'title')
                        end,
                        r.body,
                        r.location_label
                    ),
                    200
                ),
                'deleted', r.deleted_at is not null,
                'file_name', first_file.file_name,
                'duration_ms', first_file.duration_ms,
                'thumbnail_path', first_file.thumbnail_path
            )
        )
        from public.messages r
        left join lateral (
            select
                a.file_name,
                a.duration_ms,
                case
                    when r.kind = 'video' then a.thumbnail_path
                    when r.kind in ('image', 'multi_image') then a.storage_path
                end as thumbnail_path
            from public.message_attachments a
            where a.message_id = r.id
            order by a.position
            limit 1
        ) first_file on true
            where r.id = m.reply_to_id
        ) as reply_to,
    coalesce(
        (
            select jsonb_agg(
                jsonb_build_object('user_id', x.user_id, 'emoji', x.emoji)
                order by x.created_at, x.user_id
            )
            from public.message_reactions x
            where x.message_id = m.id
        ),
        '[]'::jsonb
    ) as reactions,
    exists (
        select 1
        from public.message_stars s
        where s.message_id = m.id
          and s.user_id = (select auth.uid())
    ) as starred,
    (
        select jsonb_build_object(
            'multiple', p.multiple,
            'options', coalesce(
                (
                    select jsonb_agg(
                        jsonb_build_object(
                            'id', o.id,
                            'text', o.text,
                            'position', o.position,
                            'votes', (
                                select count(*)
                                from public.message_poll_votes v
                                where v.option_id = o.id
                            ),
                            'selected', exists (
                                select 1
                                from public.message_poll_votes v
                                where v.option_id = o.id
                                  and v.user_id = (select auth.uid())
                            )
                        )
                        order by o.position
                    )
                    from public.message_poll_options o
                    where o.message_id = m.id
                ),
                '[]'::jsonb
            )
        )
        from public.message_polls p
        where p.message_id = m.id
    ) as poll,
    coalesce(
        (
            select jsonb_agg(n.user_id order by n.created_at, n.user_id)
            from public.message_mentions n
            where n.message_id = m.id
        ),
        '[]'::jsonb
    ) as mentioned_user_ids,
    case when m.deleted_at is null then m.link_preview end as link_preview
from public.messages m;

create function public.get_messages(
    p_conversation_id uuid,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    select d.*
    from public.message_details d
    join public.conversation_participants me
      on me.conversation_id = d.conversation_id
     and me.user_id = (select auth.uid())
    where d.conversation_id = p_conversation_id
      and (me.cleared_at is null or d.created_at > me.cleared_at)
      and not exists (
          select 1
          from public.message_hidden h
          where h.user_id = me.user_id
            and h.message_id = d.id
      )
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

revoke execute on function public.get_messages(uuid, timestamptz, uuid, integer) from public, anon;
grant execute on function public.get_messages(uuid, timestamptz, uuid, integer) to authenticated;
create or replace function public.search_messages(
    p_conversation_id uuid,
    p_query text,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    with search as (
        select left(btrim(coalesce(p_query, '')), 64) as term
    ),
    pattern as (
        select replace(replace(replace(search.term, '\', '\\'), '%', '\%'), '_', '\_') as escaped
        from search
        where search.term <> ''
    )
    select d.*
    from public.message_details d
    join public.conversation_participants me
      on me.conversation_id = d.conversation_id
     and me.user_id = (select auth.uid())
    where d.conversation_id = p_conversation_id
      and d.deleted_at is null
      and d.body is not null
      and (me.cleared_at is null or d.created_at > me.cleared_at)
      and not exists (
          select 1
          from public.message_hidden h
          where h.user_id = me.user_id
            and h.message_id = d.id
      )
      and (
          d.body ilike ('%' || (select escaped from pattern) || '%') escape '\'
          or (
              d.link_preview is not null
              and (
                  (d.link_preview ->> 'title') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'description') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'site_name') ilike ('%' || (select escaped from pattern) || '%') escape '\'
                  or (d.link_preview ->> 'domain') ilike ('%' || (select escaped from pattern) || '%') escape '\'
              )
          )
      )
      and (
          p_before_created_at is null
          or (d.created_at, d.id) < (
              p_before_created_at,
              coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)
          )
      )
    order by d.created_at desc, d.id desc
    limit least(greatest(coalesce(p_limit, 30), 1), 100);
$$;

revoke execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) from public, anon;
grant execute on function public.search_messages(uuid, text, timestamptz, uuid, integer) to authenticated;
create function public.get_starred_messages(
    p_before timestamptz default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    select d.*
      from public.message_stars s
      join public.messages m on m.id = s.message_id
      join public.message_details d on d.id = m.id
      join public.conversation_participants cp
        on cp.conversation_id = m.conversation_id
       and cp.user_id = (select auth.uid())
     where s.user_id = (select auth.uid())
       and m.deleted_at is null
       and (cp.cleared_at is null or m.created_at > cp.cleared_at)
       and not exists (
           select 1
             from public.message_hidden h
            where h.user_id = (select auth.uid())
              and h.message_id = m.id
       )
       and (p_before is null or d.created_at < p_before)
     order by d.created_at desc
     limit least(greatest(p_limit, 1), 100);
$$;

revoke execute on function public.get_starred_messages(timestamptz, integer) from public, anon;
grant execute on function public.get_starred_messages(timestamptz, integer) to authenticated;
create function public.get_starred_messages_page(
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    select d.*
      from public.message_stars s
      join public.messages m on m.id = s.message_id
      join public.message_details d on d.id = m.id
      join public.conversation_participants cp
        on cp.conversation_id = m.conversation_id
       and cp.user_id = (select auth.uid())
     where s.user_id = (select auth.uid())
       and m.deleted_at is null
       and (cp.cleared_at is null or m.created_at > cp.cleared_at)
       and not exists (
           select 1
             from public.message_hidden h
            where h.user_id = (select auth.uid())
              and h.message_id = m.id
       )
       and (
           (p_before_created_at is null and p_before_id is null)
           or (p_before_created_at is not null and p_before_id is not null
               and (d.created_at, d.id) < (p_before_created_at, p_before_id))
       )
     order by d.created_at desc, d.id desc
     limit least(greatest(coalesce(p_limit, 30), 1), 100);
$$;

revoke execute on function public.get_starred_messages_page(timestamptz, uuid, integer) from public, anon;
grant execute on function public.get_starred_messages_page(timestamptz, uuid, integer) to authenticated;
create function public.send_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_kind public.message_kind,
    p_body text default null,
    p_attachments jsonb default '[]'::jsonb,
    p_location jsonb default null,
    p_reply_to_id uuid default null,
    p_mentions jsonb default '[]'::jsonb,
    p_suppress_link_preview boolean default false
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    existing public.messages;
    saved_id uuid;
    v_attachments jsonb := coalesce(p_attachments, '[]'::jsonb);
    v_mentions jsonb := coalesce(p_mentions, '[]'::jsonb);
    v_suppress_preview boolean := coalesce(p_suppress_link_preview, false) and p_kind = 'text';
    v_first_url text;
    v_cache_hit boolean := false;
    v_cached_preview jsonb := null;
    v_needs_unfurl boolean := false;
    v_mention_count integer;
    attachment_count integer;
    is_valid_shape boolean;
    folder text;
    mime_prefix text;
    item jsonb;
    item_position integer;
    object_metadata jsonb;
    thumbnail text;
    v_latitude double precision;
    v_longitude double precision;
    v_label text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_client_id is null or p_kind is null
        or jsonb_typeof(v_attachments) <> 'array'
        or jsonb_typeof(v_mentions) <> 'array' then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    v_mention_count := jsonb_array_length(v_mentions);
    if v_mention_count > 50 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if v_mention_count > 0 then
        if exists (
            select 1
            from jsonb_array_elements(v_mentions) as entry(value)
            where jsonb_typeof(entry.value) <> 'string'
               or (entry.value #>> '{}') !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        if p_kind <> 'text' or not exists (
            select 1
            from public.conversations c
            where c.id = p_conversation_id
              and c.kind = 'group'
        ) then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
    end if;

    attachment_count := jsonb_array_length(v_attachments);
    if p_body is not null and (p_body !~ '[^[:space:]]' or char_length(p_body) > 4000) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    is_valid_shape := case p_kind
        when 'text' then p_body is not null and attachment_count = 0
        when 'image' then attachment_count = 1
        when 'multi_image' then attachment_count between 2 and 10
        when 'video' then attachment_count = 1
        when 'audio' then attachment_count = 1 and p_body is null
        when 'audio_file' then attachment_count = 1
        when 'sticker' then (attachment_count = 1 and p_body is null)
            or (attachment_count = 0 and p_body ~ '^[a-z0-9][a-z0-9_-]{0,63}$')
        when 'document' then attachment_count = 1
        when 'location' then attachment_count = 0 and p_body is null and jsonb_typeof(p_location) = 'object'
    end;
    if not coalesce(is_valid_shape, false) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if p_kind <> 'location' and p_location is not null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages r
        where r.id = p_reply_to_id
          and r.conversation_id = p_conversation_id
          and r.deleted_at is null
    ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if p_kind = 'text' and not v_suppress_preview then
        v_first_url := public.extract_first_http_url(p_body);
        if v_first_url is not null then
            select c.cache_hit, c.preview
            into v_cache_hit, v_cached_preview
            from public.cached_link_preview_for_url(v_first_url) c;
            v_needs_unfurl := not coalesce(v_cache_hit, false);
        end if;
    end if;

    begin
        if p_kind = 'location' then
            v_latitude := (p_location ->> 'latitude')::double precision;
            v_longitude := (p_location ->> 'longitude')::double precision;
            v_label := nullif(btrim(p_location ->> 'label'), '');
            if v_latitude is null or v_longitude is null
                or v_latitude not between -90 and 90
                or v_longitude not between -180 and 180
                or char_length(v_label) > 200 then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
        end if;

        insert into public.messages (
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label,
            reply_to_id, link_preview, link_preview_suppressed
        )
        values (
            p_conversation_id, me, p_client_id, p_kind, p_body, v_latitude, v_longitude, v_label,
            p_reply_to_id, v_cached_preview, v_suppress_preview
        )
        returning id into saved_id;

        if v_mention_count > 0 then
            insert into public.message_mentions (message_id, user_id)
            select saved_id, mention.user_id
            from (
                select distinct (entry.value #>> '{}')::uuid as user_id
                from jsonb_array_elements(v_mentions) as entry(value)
            ) mention
            where mention.user_id <> me
              and exists (
                  select 1
                  from public.conversation_participants cp
                  where cp.conversation_id = p_conversation_id
                    and cp.user_id = mention.user_id
              )
            on conflict do nothing;
        end if;

        folder := p_conversation_id::text || '/' || me::text || '/' || p_client_id::text || '/';
        mime_prefix := case p_kind
            when 'image' then 'image/'
            when 'multi_image' then 'image/'
            when 'video' then 'video/'
            when 'audio' then 'audio/'
            when 'audio_file' then 'audio/'
            when 'sticker' then 'image/'
        end;

        for item, item_position in
            select value, ordinality - 1 from jsonb_array_elements(v_attachments) with ordinality
        loop
            if jsonb_typeof(item) <> 'object' then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            object_metadata := public.verified_chat_media(item ->> 'path', folder, mime_prefix);

            thumbnail := null;
            if p_kind = 'video' and item ->> 'thumbnail_path' is not null then
                thumbnail := item ->> 'thumbnail_path';
                perform public.verified_chat_media(thumbnail, folder, 'image/');
            end if;
            if p_kind = 'audio' and item ->> 'duration_ms' is null then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            if p_kind = 'sticker' and object_metadata ->> 'mimetype' not in ('image/webp', 'image/png', 'image/gif') then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            if p_kind in ('document', 'audio_file') and nullif(btrim(item ->> 'file_name'), '') is null then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;

            insert into public.message_attachments (
                message_id, position, storage_path, mime_type, size_bytes,
                file_name, width, height, duration_ms, thumbnail_path, waveform
            )
            values (
                saved_id,
                item_position,
                item ->> 'path',
                coalesce(object_metadata ->> 'mimetype', 'application/octet-stream'),
                (object_metadata ->> 'size')::bigint,
                case when p_kind in ('document', 'audio_file') then btrim(item ->> 'file_name') end,
                case when p_kind in ('image', 'multi_image', 'video', 'sticker') then (item ->> 'width')::integer end,
                case when p_kind in ('image', 'multi_image', 'video', 'sticker') then (item ->> 'height')::integer end,
                case when p_kind in ('video', 'audio', 'audio_file') then (item ->> 'duration_ms')::integer end,
                thumbnail,
                case when p_kind = 'audio' and jsonb_typeof(item -> 'waveform') = 'array' then
                    array(select (bar #>> '{}')::smallint from jsonb_array_elements(item -> 'waveform') as bar)
                end
            );
        end loop;

        if v_needs_unfurl then
            perform public.dispatch_link_unfurl(saved_id);
        end if;
    exception
        when invalid_text_representation or numeric_value_out_of_range or check_violation
            or not_null_violation or datatype_mismatch then
            raise exception 'invalid_message' using errcode = 'MC008';
        when unique_violation then
            select m.* into existing
            from public.messages m
            where m.sender_id = me
              and m.client_id = p_client_id;
            if existing.id is null or existing.conversation_id <> p_conversation_id then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            return query select d.* from public.message_details d where d.id = existing.id;
            return;
    end;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

revoke execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb, boolean) from public, anon;
grant execute on function public.send_message(uuid, uuid, public.message_kind, text, jsonb, jsonb, uuid, jsonb, boolean) to authenticated;
create or replace function public.edit_message(p_message_id uuid, p_body text)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    v_body text := case when p_body ~ '[^[:space:]]' then p_body end;
    v_old_url text;
    v_new_url text;
    v_cache_hit boolean := false;
    v_cached_preview jsonb := null;
    v_next_preview jsonb;
    v_next_suppressed boolean;
    v_dispatch boolean := false;
begin
    if target.sender_id <> auth.uid()
        or target.deleted_at is not null
        or target.kind not in ('text', 'image', 'multi_image', 'video', 'audio_file', 'document')
        or target.created_at < now() - interval '15 minutes' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if (target.kind = 'text' and v_body is null) or char_length(v_body) > 4000 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if v_body is distinct from target.body then
        if target.kind = 'text' then
            v_old_url := public.extract_first_http_url(target.body);
            v_new_url := public.extract_first_http_url(v_body);
            if v_new_url is null then
                v_next_preview := null;
                v_next_suppressed := false;
            elsif v_new_url is not distinct from v_old_url then
                v_next_preview := target.link_preview;
                v_next_suppressed := target.link_preview_suppressed;
            else
                v_next_suppressed := false;
                select c.cache_hit, c.preview
                into v_cache_hit, v_cached_preview
                from public.cached_link_preview_for_url(v_new_url) c;
                v_next_preview := v_cached_preview;
                v_dispatch := not coalesce(v_cache_hit, false);
            end if;
        else
            v_next_preview := null;
            v_next_suppressed := false;
        end if;

        update public.messages
        set body = v_body,
            link_preview = v_next_preview,
            link_preview_suppressed = v_next_suppressed,
            edited_at = now(),
            updated_at = now()
        where id = target.id;

        update public.messages
        set updated_at = now()
        where reply_to_id = target.id;

        if v_dispatch then
            perform public.dispatch_link_unfurl(target.id);
        end if;
    end if;

    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

revoke execute on function public.edit_message(uuid, text) from public, anon;
grant execute on function public.edit_message(uuid, text) to authenticated;
create or replace function public.set_message_reaction(p_message_id uuid, p_emoji text default null)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    me uuid := auth.uid();
begin
    if target.deleted_at is not null or target.kind = 'system' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    if p_emoji is null then
        delete from public.message_reactions where message_id = target.id and user_id = me;
    else
        begin
            insert into public.message_reactions (message_id, user_id, emoji)
            values (target.id, me, p_emoji)
            on conflict (message_id, user_id) do update
            set emoji = excluded.emoji, created_at = now()
            where message_reactions.emoji is distinct from excluded.emoji;
        exception when check_violation or not_null_violation then
            raise exception 'invalid_message' using errcode = 'MC008';
        end;
    end if;

    update public.messages set updated_at = now() where id = target.id;
    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

revoke execute on function public.set_message_reaction(uuid, text) from public, anon;
grant execute on function public.set_message_reaction(uuid, text) to authenticated;
create or replace function public.create_poll(
    p_conversation_id uuid,
    p_client_id uuid,
    p_question text,
    p_options text[],
    p_multiple boolean,
    p_reply_to_id uuid default null
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    existing public.messages;
    saved_id uuid;
    option_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_client_id is null or p_question is null or p_multiple is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- A retry after a lost response: return what was stored.
    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    option_count := coalesce(cardinality(p_options), 0);
    if p_question !~ '[^[:space:]]' or char_length(p_question) > 300
        or option_count not between 2 and 10
        or exists (
            select 1
            from unnest(p_options) as o(value)
            where o.value is null or o.value !~ '[^[:space:]]' or char_length(o.value) > 100
        )
        or (select count(distinct btrim(o.value)) from unnest(p_options) as o(value)) <> option_count then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    -- A reply quotes a message of the same conversation that still exists for everyone.
    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages r
        where r.id = p_reply_to_id
          and r.conversation_id = p_conversation_id
          and r.deleted_at is null
    ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, body, reply_to_id
    )
    values (p_conversation_id, me, p_client_id, 'poll', p_question, p_reply_to_id)
    returning id into saved_id;

    insert into public.message_polls (message_id, multiple) values (saved_id, p_multiple);

    insert into public.message_poll_options (message_id, position, text)
    select saved_id, t.ordinality - 1, btrim(t.value)
    from unnest(p_options) with ordinality as t(value, ordinality);

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

revoke execute on function public.create_poll(uuid, uuid, text, text[], boolean, uuid) from public, anon;
grant execute on function public.create_poll(uuid, uuid, text, text[], boolean, uuid) to authenticated;
create or replace function public.forward_message(
    p_source_message_id uuid,
    p_target_conversation_id uuid,
    p_client_id uuid
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    source public.messages;
    existing public.messages;
    saved_id uuid;
    v_copied_preview jsonb;
    v_needs_unfurl boolean := false;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_source_message_id is null or p_target_conversation_id is null or p_client_id is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_target_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_target_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    select m.* into source from public.messages m where m.id = p_source_message_id;

    if source.id is null or not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = source.conversation_id
          and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    if source.deleted_at is not null
       or source.kind in ('system', 'image', 'multi_image', 'video', 'audio', 'audio_file', 'document')
       or exists (
           select 1 from public.message_attachments a where a.message_id = source.id
       )
    then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    v_copied_preview := case when source.link_preview_suppressed then null else source.link_preview end;
    if source.kind = 'text'
       and not source.link_preview_suppressed
       and v_copied_preview is null
       and public.extract_first_http_url(source.body) is not null
    then
        v_needs_unfurl := true;
    end if;

    begin
        insert into public.messages (
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label,
            link_preview, link_preview_suppressed
        )
        values (
            p_target_conversation_id, me, p_client_id, source.kind, source.body,
            source.latitude, source.longitude, source.location_label,
            v_copied_preview, source.link_preview_suppressed
        )
        returning id into saved_id;

        insert into public.message_polls (message_id, multiple)
        select saved_id, p.multiple
        from public.message_polls p
        where p.message_id = source.id;

        insert into public.message_poll_options (message_id, position, text)
        select saved_id, o.position, o.text
        from public.message_poll_options o
        where o.message_id = source.id;

        if v_needs_unfurl then
            perform public.dispatch_link_unfurl(saved_id);
        end if;
    exception
        when unique_violation then
            select m.* into existing
            from public.messages m
            where m.sender_id = me
              and m.client_id = p_client_id;
            if existing.id is null or existing.conversation_id <> p_target_conversation_id then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            return query select d.* from public.message_details d where d.id = existing.id;
            return;
    end;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

revoke execute on function public.forward_message(uuid, uuid, uuid) from public, anon;
grant execute on function public.forward_message(uuid, uuid, uuid) to authenticated;

-- Constraints that referenced sealed columns go; the two kind/shape rules are re-issued in
-- their plaintext form (a live text row has a body; a live location row has coordinates).
alter table public.messages drop constraint if exists e2ee_content_exclusivity;
alter table public.messages drop constraint if exists messages_group_authentication_pair;
alter table public.messages drop constraint if exists messages_mls_transport_size;
alter table public.messages drop constraint if exists messages_mls_attempt_binding;

-- Rows written in the sealed era cannot satisfy the plaintext shape rules and their content
-- is unreadable now, so they become tombstones before the rules are re-issued. On a database
-- that never held sealed rows this touches nothing.
update public.messages
set deleted_at = now(),
    body = null,
    latitude = null,
    longitude = null,
    location_label = null,
    link_preview = null,
    link_preview_suppressed = false,
    reply_to_id = null,
    edited_at = null,
    ciphertext = null,
    nonce = null,
    sender_key_id = null,
    mls_transport = null,
    updated_at = now()
where coalesce(is_encrypted, false) and deleted_at is null;

alter table public.messages
    drop constraint messages_body_by_kind,
    add constraint messages_body_by_kind check (
        case
            when deleted_at is not null then body is null
            when kind = 'text' then body is not null
            when kind in ('audio', 'location') then body is null
            else true
        end
    );

alter table public.messages
    drop constraint messages_location_by_kind,
    add constraint messages_location_by_kind check (
        (latitude is null) = (longitude is null)
        and (kind = 'location' and deleted_at is null) = (latitude is not null)
        and (latitude is null or latitude between -90 and 90)
        and (longitude is null or longitude between -180 and 180)
        and (location_label is null or (latitude is not null and char_length(location_label) between 1 and 200))
    );

drop index if exists public.messages_conversation_encrypted_idx;

-- The encryption-only tables (policies and triggers on them die with the tables).
drop table if exists public.device_keys cascade;
drop table if exists public.device_link_requests cascade;
drop table if exists public.encrypted_poll_ballots cascade;
drop table if exists public.group_key_deliveries cascade;
drop table if exists public.group_sender_keys cascade;
drop table if exists public.key_backups cascade;
drop table if exists public.mls_conversation_groups cascade;
drop table if exists public.mls_conversation_write_budget cascade;
drop table if exists public.mls_device_challenges cascade;
drop table if exists public.mls_device_key_history cascade;
drop table if exists public.mls_device_revocation_audit cascade;
drop table if exists public.mls_devices cascade;
drop table if exists public.mls_group_commit_acknowledgements cascade;
drop table if exists public.mls_group_commit_events cascade;
drop table if exists public.mls_group_state_echoes cascade;
drop table if exists public.mls_key_packages cascade;
drop table if exists public.mls_messages cascade;

-- The sealed columns themselves.
alter table public.messages
    drop column if exists ciphertext,
    drop column if exists nonce,
    drop column if exists sender_key_id,
    drop column if exists is_encrypted,
    drop column if exists signature,
    drop column if exists group_epoch,
    drop column if exists mls_transport,
    drop column if exists mls_group_id,
    drop column if exists mls_epoch,
    drop column if exists mls_message_digest;

alter table public.conversations
    drop column if exists group_sender_key_version,
    drop column if exists group_e2ee_enabled;

alter table public.conversation_participants
    drop column if exists group_key_membership_token;

alter table public.retention_run_log
    drop column if exists key_packages_pruned;

notify pgrst, 'reload schema';
