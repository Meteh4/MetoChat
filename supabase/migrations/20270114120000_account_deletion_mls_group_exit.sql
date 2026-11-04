-- Account deletion already verifies a fresh GoTrue OTP, but its 2026 orchestrator predates
-- the MLS membership/role guards. Deleting a member of an activated group raised ML039 and
-- rolled back the ENTIRE account erasure. An OTP-authorized account exit must be immediate:
-- revoke server membership in the same transaction and freeze the old MLS epoch until the
-- surviving installations publish/ACK/activate a genuine signed Remove Commit. A server
-- marker is not a native Commit and does not revoke ciphertext already held by old devices.
--
-- The existing departure queue used a profile FK which would cascade-delete the freeze
-- marker during account erasure. Replace that FK with an INSERT-time live-profile check;
-- only genuinely deleted users' pending markers survive until rekey. Both tables are
-- inaccessible directly to authenticated/anon clients. Conversation deletion still cascades.
alter table public.mls_group_leave_requests
    drop constraint mls_group_leave_requests_requester_id_fkey;

create function public.require_live_mls_group_leave_requester()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    perform 1 from public.profiles p where p.id = new.requester_id for key share;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return new;
end;
$$;
create trigger mls_group_leave_request_live_profile
    before insert or update of requester_id on public.mls_group_leave_requests
    for each row execute function public.require_live_mls_group_leave_requester();
revoke execute on function public.require_live_mls_group_leave_requester()
    from public, anon, authenticated;

-- Cleanup only orphaned ACCOUNT-DELETION markers once a peer's native Remove Commit is
-- actually activated. Keep the ordinary self-leave status/retry history for live accounts.
create function public.clear_deleted_mls_group_departures()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    delete from public.mls_group_leave_requests r
    using public.mls_group_immediate_leaves l
    where l.conversation_id = new.conversation_id and l.from_epoch = new.from_epoch
      and r.conversation_id = l.conversation_id and r.requester_id = l.member_id
      and not exists (select 1 from public.profiles p where p.id = r.requester_id)
      and not new.to_roster @> jsonb_build_array(jsonb_build_object('user_id', l.member_id));
    return null;
end;
$$;
create trigger mls_epoch_commits_clear_deleted_departures
    after update of activated_at on public.mls_epoch_commits
    for each row when (old.activated_at is null and new.activated_at is not null)
    execute function public.clear_deleted_mls_group_departures();
revoke execute on function public.clear_deleted_mls_group_departures()
    from public, anon, authenticated;

-- Callable only by the OTP-verified delete_account orchestrator, never by PostgREST users.
-- Equivalent to an immediate self-leave, except that the user's MLS device may be lost or
-- revoked: proof of email possession authorizes ACCOUNT deletion, not an MLS send.
create function public.leave_mls_group_for_account_deletion(p_conversation_id uuid)
returns void language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    state public.mls_conversation_sessions%rowtype;
    revision integer;
    participant_count integer;
    exited_count integer;
    old_role text;
    successor uuid;
    expected_members jsonb;
    actual_members jsonb;
    deleted_member boolean;
begin
    if me is null then raise exception 'not_authenticated' using errcode = 'MC401'; end if;
    select c.group_sender_key_version into revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.epoch < 1 then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select cp.role into old_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me for update;
    if not found or not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me))
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into participant_count from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id;
    if participant_count < 2 then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into exited_count from public.mls_group_immediate_leaves l
    where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch;
    if revision is distinct from state.membership_revision + exited_count or
        state.membership_revision >= 2147483647 - exited_count or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.activated_at is null) or
        exists (select 1 from public.mls_group_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_immediate_removal_intents i
            where i.conversation_id = p_conversation_id and i.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = p_conversation_id and
                (l.from_epoch = state.epoch and
                    (l.from_revision <> state.membership_revision or
                     l.from_roster <> state.roster or l.member_id = me) or
                 l.from_epoch > state.epoch))
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select coalesce(jsonb_agg(user_id order by user_id), '[]'::jsonb) into expected_members
    from (select distinct (leaf ->> 'user_id')::uuid as user_id
        from jsonb_array_elements(state.roster) leaf
        where not exists (select 1 from public.mls_group_immediate_leaves l
            where l.conversation_id = p_conversation_id and l.from_epoch = state.epoch
              and l.member_id::text = leaf ->> 'user_id')) members;
    select coalesce(jsonb_agg(cp.user_id order by cp.user_id), '[]'::jsonb) into actual_members
    from public.conversation_participants cp where cp.conversation_id = p_conversation_id;
    if actual_members <> expected_members then
        raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;

    insert into public.mls_group_leave_requests(conversation_id, requester_id)
    values (p_conversation_id, me) on conflict (conversation_id, requester_id) do nothing;
    insert into public.mls_group_immediate_leaves(
        conversation_id, member_id, from_epoch, from_revision, from_roster)
    values (p_conversation_id, me, state.epoch, state.membership_revision, state.roster);
    if old_role = 'admin' and not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id <> me and cp.role = 'admin'
    ) then
        select cp.user_id into successor from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id <> me
        order by cp.joined_at, cp.user_id limit 1 for update;
        if successor is null then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
        perform pg_catalog.set_config('metochat.mls_group_role',
            p_conversation_id::text || ':' || successor::text || ':admin', true);
        update public.conversation_participants cp set role = 'admin'
        where cp.conversation_id = p_conversation_id and cp.user_id = successor;
        perform pg_catalog.set_config('metochat.mls_group_role', '', true);
    end if;
    perform pg_catalog.set_config('metochat.mls_group_mutation',
        p_conversation_id::text || ':' || me::text, true);
    delete from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    deleted_member := found;
    perform pg_catalog.set_config('metochat.mls_group_mutation', '', true);
    if not deleted_member or (select c.group_sender_key_version from public.conversations c
        where c.id = p_conversation_id) is distinct from revision + 1 or
        (select count(*) from public.conversation_participants cp
            where cp.conversation_id = p_conversation_id) <> participant_count - 1
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
end;
$$;
revoke execute on function public.leave_mls_group_for_account_deletion(uuid)
    from public, anon, authenticated;

-- A deleted group's original Welcome author cascades the initial Welcome away. Once MLS
-- was enabled, the immutable session itself is the bootstrap anchor; a later epoch STILL
-- needs an exact activated predecessor Commit. No new epoch-1 session can be fabricated.
create or replace function public.require_mls_initial_welcome_for_session()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    initial public.mls_initial_welcomes%rowtype;
begin
    select w.* into initial from public.mls_initial_welcomes w
    join public.conversations c on c.id = w.conversation_id and c.mls_from_creation
    where w.conversation_id = new.conversation_id;
    -- The original Welcome is CASCADE-deleted with its author during account erasure.
    -- An already ENABLED session was verified against that Welcome at activation; its
    -- monotonic group_id and the exact activated predecessor Commit remain mandatory.
    -- Never allow a new bootstrap, an epoch-1 edit or a session INSERT without a Welcome.
    if not found then
        if tg_op <> 'UPDATE' or not old.enabled or new.epoch = 1 or
            new.group_id is distinct from old.group_id
        then raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024'; end if;
    elsif new.group_id is distinct from initial.group_id then
        raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
    end if;
    if new.epoch = 1 then
        if new.membership_revision is distinct from initial.membership_revision or
            new.roster is distinct from initial.roster
        then raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024'; end if;
    elsif tg_op <> 'UPDATE' or not old.enabled or new.epoch < old.epoch or
        (new.epoch = old.epoch and
            (new.membership_revision is distinct from old.membership_revision or
             new.roster is distinct from old.roster)) or
        (new.epoch <> old.epoch and not exists (select 1 from public.mls_epoch_commits c
            where c.conversation_id = new.conversation_id and c.from_epoch = old.epoch and
                c.to_epoch = new.epoch and c.group_id = new.group_id and
                c.from_membership_revision = old.membership_revision and
                c.from_roster = old.roster and c.to_membership_revision = new.membership_revision and
                c.to_roster = new.roster and c.activated_at is not null))
    then raise exception 'mls_epoch_commit_required' using errcode = 'ML036'; end if;
    return new;
end;
$$;

-- Keep the original erasure pipeline, including OTP, Storage, PII scrubbing and tombstones;
-- replace only group classification and protected membership/role mutations.
create or replace function public.delete_account(
    p_email text,
    p_code text
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_email text := lower(btrim(coalesce(p_email, '')));
    v_code text := regexp_replace(coalesce(p_code, ''), '[[:space:]]+', '', 'g');
    v_user_email text;
    v_reauth_token text;
    v_reauth_sent_at timestamptz;
    v_token_hash text;
    v_username text;
    v_display_label text;
    v_deleted_conversations uuid[] := '{}'::uuid[];
    v_surviving_groups uuid[] := '{}'::uuid[];
    v_affected_conversations uuid[] := '{}'::uuid[];
    v_conv record;
    v_conv_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    select lower(btrim(coalesce(u.email, ''))), u.reauthentication_token, u.reauthentication_sent_at
    into v_user_email, v_reauth_token, v_reauth_sent_at
    from auth.users u
    where u.id = me
    for update;

    if not found then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    if v_email = '' or v_user_email = '' or v_email <> v_user_email then
        raise exception 'account_deletion_email_mismatch' using errcode = 'MC022';
    end if;

    if v_code !~ '^[0-9]{6,10}$' then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    v_token_hash := encode(
        extensions.digest(convert_to(v_user_email || v_code, 'UTF8'), 'sha224'),
        'hex'
    );

    if not (
        (
            coalesce(v_reauth_token, '') <> ''
            and v_reauth_token = v_token_hash
            and v_reauth_sent_at is not null
            and v_reauth_sent_at >= now() - interval '15 minutes'
        )
        or exists (
            select 1
            from auth.one_time_tokens ott
            where ott.user_id = me
              and ott.token_type = 'reauthentication_token'::auth.one_time_token_type
              and ott.token_hash = v_token_hash
              and ott.created_at >= now() - interval '15 minutes'
        )
    ) then
        raise exception 'account_deletion_invalid_code' using errcode = 'MC023';
    end if;

    select p.username, coalesce(nullif(btrim(p.display_name), ''), '@' || p.username)
    into v_username, v_display_label
    from public.profiles p
    where p.id = me;

    -- Lock every conversation the user participates in (deterministic order avoids deadlocks).
    for v_conv in
        select c.id, c.kind, c.mls_from_creation,
            coalesce(s.enabled, false) as mls_enabled
        from public.conversations c
        left join public.mls_conversation_sessions s on s.conversation_id = c.id
        where exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = c.id
              and cp.user_id = me
        )
        order by c.id
        for update of c
    loop
        if v_conv.kind = 'direct' or not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv.id
              and cp.user_id <> me
        ) or (v_conv.kind = 'group' and v_conv.mls_from_creation and
            not v_conv.mls_enabled) then
            -- A group without an activated MLS epoch cannot survive its founder's deleted
            -- identity or finish its original Welcome. Erase this unfinished group instead.
            v_deleted_conversations := array_append(v_deleted_conversations, v_conv.id);
            perform public.signal_conversation_participants(v_conv.id);
            perform public.broadcast_signal(
                'conversation:' || v_conv.id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv.id)
            );
        else
            v_surviving_groups := array_append(v_surviving_groups, v_conv.id);
        end if;
    end loop;

    -- Collect all surviving conversations whose messages, reactions, or poll votes change.
    select coalesce(array_agg(distinct sub.conversation_id), '{}'::uuid[])
    into v_affected_conversations
    from (
        select unnest(v_surviving_groups) as conversation_id
        union
        select m.conversation_id
        from public.messages m
        where m.conversation_id <> all (v_deleted_conversations)
          and (
              m.sender_id = me
              or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
          )
        union
        select m.conversation_id
        from public.message_reactions r
        join public.messages m on m.id = r.message_id
        where r.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
        union
        select m.conversation_id
        from public.message_poll_votes v
        join public.messages m on m.id = v.message_id
        where v.user_id = me
          and m.conversation_id <> all (v_deleted_conversations)
    ) sub;

    -- Leave surviving group conversations and promote the longest-standing member if no admin remains.
    foreach v_conv_id in array v_surviving_groups
    loop
        if exists (
            select 1 from public.conversations c
            join public.mls_conversation_sessions s on s.conversation_id = c.id
            where c.id = v_conv_id and c.mls_from_creation and s.enabled
        ) then
            -- Verified OTP, exact conversation/member GUC, and a persistent departure record.
            -- Peers must author a genuine signed Remove Commit before sends resume.
            perform public.leave_mls_group_for_account_deletion(v_conv_id);
        else
            delete from public.conversation_participants cp
            where cp.conversation_id = v_conv_id and cp.user_id = me;

            if exists (
                select 1
                from public.conversation_participants cp
                where cp.conversation_id = v_conv_id
            ) and not exists (
                select 1
                from public.conversation_participants cp
                where cp.conversation_id = v_conv_id
                  and cp.role = 'admin'
            ) then
                update public.conversation_participants
                set role = 'admin'
                where conversation_id = v_conv_id
                  and user_id = (
                      select cp.user_id
                      from public.conversation_participants cp
                      where cp.conversation_id = v_conv_id
                      order by cp.joined_at asc, cp.user_id asc
                      limit 1
                  );
            end if;
        end if;
    end loop;

    -- Clear group photo references that point into the deleting user's Storage folder.
    update public.conversations c
    set group_photo_path = null
    where c.kind = 'group'
      and c.group_photo_path is not null
      and c.id <> all (v_deleted_conversations)
      and (storage.foldername(c.group_photo_path))[2] = me::text;

    -- Allow direct deletion from `storage.objects` within this transaction (`storage.protect_delete`).
    perform set_config('storage.allow_delete_query', 'true', true);

    delete from storage.objects o
    where o.bucket_id in ('avatars', 'sticker-library', 'dsar-exports')
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[1] = me::text
      );

    delete from storage.objects o
    where o.bucket_id = 'chat-media'
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[2] = me::text
          or (storage.foldername(o.name))[1] = any (
              select d::text from unnest(v_deleted_conversations) as d
          )
          or exists (
              select 1
              from public.message_attachments a
              join public.messages m on m.id = a.message_id
              where m.sender_id = me
                and (a.storage_path = o.name or a.thumbnail_path = o.name)
          )
      );

    -- Record PII-free sync tombstones for messages removed from surviving conversations.
    insert into public.message_tombstones (message_id, conversation_id, deleted_at)
    select m.id, m.conversation_id, now()
    from public.messages m
    where m.conversation_id <> all (v_deleted_conversations)
      and (
          m.sender_id = me
          or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label)
      )
    on conflict (message_id) do update
        set deleted_at = excluded.deleted_at;

    -- Scrub reply quotes on surviving messages that quoted any message being removed.
    update public.messages quoting
    set reply_to_id = null,
        updated_at = now()
    where quoting.reply_to_id is not null
      and quoting.conversation_id <> all (v_deleted_conversations)
      and exists (
          select 1
          from public.messages target
          where target.id = quoting.reply_to_id
            and (
                target.sender_id = me
                or public.is_system_event_for_user(target.kind, target.body, me, v_username, v_display_label)
            )
      );

    -- Bump `updated_at` on surviving messages where the user reacted or voted in a poll.
    update public.messages m
    set updated_at = now()
    where m.conversation_id <> all (v_deleted_conversations)
      and m.sender_id <> me
      and (
          exists (
              select 1
              from public.message_reactions r
              where r.message_id = m.id
                and r.user_id = me
          )
          or exists (
              select 1
              from public.message_poll_votes v
              where v.message_id = m.id
                and v.user_id = me
          )
      );

    delete from public.message_reactions where user_id = me;
    delete from public.message_poll_votes where user_id = me;
    delete from public.message_stars where user_id = me;
    delete from public.message_hidden where user_id = me;

    -- Hard-delete the user's messages and membership system events naming the user.
    delete from public.messages m
    where m.sender_id = me
       or public.is_system_event_for_user(m.kind, m.body, me, v_username, v_display_label);

    -- Delete direct conversations and now-empty group conversations in full.
    if cardinality(v_deleted_conversations) > 0 then
        delete from public.conversations c
        where c.id = any (v_deleted_conversations);
    end if;

    -- Refresh `last_message_at` and signal surviving affected conversations.
    foreach v_conv_id in array v_affected_conversations
    loop
        if exists (select 1 from public.conversations c where c.id = v_conv_id) then
            update public.conversations c
            set last_message_at = (
                select max(m.created_at)
                from public.messages m
                where m.conversation_id = c.id
            )
            where c.id = v_conv_id;

            perform public.broadcast_signal(
                'conversation:' || v_conv_id,
                'messages_changed',
                jsonb_build_object('conversation_id', v_conv_id)
            );
            perform public.signal_conversation_participants(v_conv_id);
        end if;
    end loop;

    -- Emit Realtime UPDATE events before hard-deleting relationship rows so connected peers'
    -- RLS-filtered Postgres Changes subscriptions (`friendshipChanges`, `blockChanges`) fire
    -- immediately and evict the deleted user from local caches (`20261025120000_user_relationships.sql`).
    update public.user_blocks
    set unblocked_at = now()
    where (blocker_id = me or blocked_id = me)
      and unblocked_at is null;

    update public.friendships
    set status = 'declined',
        responded_at = now()
    where (requester_id = me or addressee_id = me)
      and status <> 'declined';

    -- Erase DSAR exports, push tokens, preferences, sticker backups, reports, blocks, friendships, profile, and auth user.
    delete from public.dsar_export_jobs where user_id = me;
    delete from public.device_tokens where user_id = me;
    delete from public.notification_preferences where user_id = me;
    delete from public.sticker_pack_items where user_id = me;
    delete from public.sticker_packs where user_id = me;
    delete from public.user_reports where reporter_id = me or reported_id = me;
    delete from public.user_blocks where blocker_id = me or blocked_id = me;
    delete from public.friendships where requester_id = me or addressee_id = me;
    delete from public.conversation_participants where user_id = me;
    delete from public.profiles where id = me;
    -- Profile deletion intentionally retains only the minimal frozen departure records
    -- needed to let surviving members rekey. Drop unrelated historical/queued requests.
    delete from public.mls_group_leave_requests r
    where r.requester_id = me and not exists (
        select 1 from public.mls_group_immediate_leaves l
        where l.conversation_id = r.conversation_id and l.member_id = me
    );
    delete from auth.users where id = me;
end;
$$;

comment on function public.delete_account(text, text) is
    'Atomically verifies a fresh reauthentication OTP, erases the signed-in account and its data, and records pending MLS group departures so peers must rekey before sending again.';
revoke execute on function public.delete_account(text, text) from public, anon;
grant execute on function public.delete_account(text, text) to authenticated;
notify pgrst, 'reload schema';
