-- Copyright MetoChat contributors.
-- =============================================================================================
-- Account deletion (right to be forgotten, ADR 0036):
--
--   1. `public.message_tombstones`: PII-free sync tombstones (`message_id`, `conversation_id`,
--      `deleted_at`) for messages hard-deleted from surviving conversations so offline-first peer
--      devices evict cached rows through `get_message_changes().removed_ids`.
--   2. `public.get_message_changes`: includes `message_tombstones` in `removed_ids` alongside
--      `message_hidden`.
--   3. `public.delete_account(p_email, p_code)`: single-transaction `security definer`
--      orchestrator that verifies the caller's email and GoTrue reauthentication OTP (`sha224`
--      digest, 15-minute expiry window), cleans up Storage (`avatars`, `sticker-library`,
--      `chat-media`), handles conversation participation and group admin succession, records
--      sync tombstones, and permanently erases the user's messages, reactions, poll votes, stars,
--      sticker packs, device tokens, notification preferences, user reports, blocks, friendships,
--      profile, and `auth.users` record.
--
-- Error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--   MC401 not_authenticated                caller is not signed in
--   MC022 account_deletion_email_mismatch  entered email does not match the signed-in account
--   MC023 account_deletion_invalid_code    verification code is invalid or expired
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. PII-free sync tombstones for hard-deleted messages in surviving conversations
-- ---------------------------------------------------------------------------------------------

create table public.message_tombstones (
    message_id uuid primary key,
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    deleted_at timestamptz not null default now()
);

comment on table public.message_tombstones is
    'PII-free sync tombstones for hard-deleted messages in surviving conversations (ADR 0036). Holds only opaque UUIDs and deletion time so get_message_changes() can evict cached rows on peer devices.';

create index message_tombstones_conversation_deleted_idx
    on public.message_tombstones (conversation_id, deleted_at, message_id);

alter table public.message_tombstones enable row level security;

create policy "Participants can read conversation message tombstones"
    on public.message_tombstones for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = message_tombstones.conversation_id
          and cp.user_id = (select auth.uid())
    ));

revoke all on public.message_tombstones from anon;
grant select on public.message_tombstones to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 2. get_message_changes: union personal `message_hidden` rows with `message_tombstones`
-- ---------------------------------------------------------------------------------------------

create or replace function public.get_message_changes(
    p_conversation_id uuid,
    p_since timestamptz,
    p_limit integer default 200
)
returns jsonb
language plpgsql
stable
security invoker
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_cleared_at timestamptz;
    v_limit integer := least(greatest(coalesce(p_limit, 200), 1), 500);
    v_rows jsonb;
    v_count integer;
    v_removed jsonb;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_since is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select cp.cleared_at into v_cleared_at
    from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id
      and cp.user_id = me;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- One row more than asked tells whether more follow.
    select coalesce(jsonb_agg(to_jsonb(changed) order by changed.updated_at, changed.id), '[]'::jsonb), count(*)
    into v_rows, v_count
    from (
        select d.*
        from public.message_details d
        where d.conversation_id = p_conversation_id
          and d.updated_at > p_since
          and (v_cleared_at is null or d.created_at > v_cleared_at)
          and not exists (
              select 1
              from public.message_hidden h
              where h.user_id = me
                and h.message_id = d.id
          )
        order by d.updated_at, d.id
        limit v_limit + 1
    ) changed;

    select coalesce(jsonb_agg(removed.message_id order by removed.removed_at, removed.message_id), '[]'::jsonb)
    into v_removed
    from (
        select sub.message_id, min(sub.removed_at) as removed_at
        from (
            select h.message_id, h.hidden_at as removed_at
            from public.message_hidden h
            join public.messages m on m.id = h.message_id
            where h.user_id = me
              and h.hidden_at > p_since
              and m.conversation_id = p_conversation_id
            union all
            select t.message_id, t.deleted_at as removed_at
            from public.message_tombstones t
            where t.conversation_id = p_conversation_id
              and t.deleted_at > p_since
        ) sub
        group by sub.message_id
        order by min(sub.removed_at), sub.message_id
        limit 1000
    ) removed;

    if v_count > v_limit then
        v_rows := v_rows - v_limit;
        return jsonb_build_object(
            'messages', v_rows,
            'removed_ids', v_removed,
            'cleared_at', v_cleared_at,
            'has_more', true,
            'next_since', v_rows -> (v_limit - 1) -> 'updated_at'
        );
    end if;
    return jsonb_build_object(
        'messages', v_rows,
        'removed_ids', v_removed,
        'cleared_at', v_cleared_at,
        'has_more', false,
        'next_since', now()
    );
end;
$$;

revoke execute on function public.get_message_changes(uuid, timestamptz, integer) from public, anon;
grant execute on function public.get_message_changes(uuid, timestamptz, integer) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 2b. Group membership system events: include actor_id & member_id and match on account deletion
-- ---------------------------------------------------------------------------------------------

create or replace function public.insert_group_membership_event(
    p_conversation_id uuid,
    p_event text,
    p_actor_id uuid,
    p_member_id uuid
)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor_name text;
    member_name text;
begin
    if p_event not in ('member_added', 'member_removed', 'member_left') then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    select coalesce(nullif(btrim(profile.display_name), ''), '@' || profile.username)
    into actor_name
    from public.profiles profile
    where profile.id = p_actor_id;
    select coalesce(nullif(btrim(profile.display_name), ''), '@' || profile.username)
    into member_name
    from public.profiles profile
    where profile.id = p_member_id;

    if actor_name is null or member_name is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    insert into public.messages (conversation_id, sender_id, client_id, kind, body)
    values (
        p_conversation_id,
        p_actor_id,
        gen_random_uuid(),
        'system',
        jsonb_build_object(
            'event', p_event,
            'actor_id', p_actor_id,
            'member_id', p_member_id,
            'actor_name', actor_name,
            'member_name', member_name
        )::text
    );
end;
$$;

revoke execute on function public.insert_group_membership_event(uuid, text, uuid, uuid) from public, anon, authenticated;

create or replace function public.is_system_event_for_user(
    p_kind public.message_kind,
    p_body text,
    p_user_id uuid,
    p_username text,
    p_display_label text
)
returns boolean
language plpgsql
immutable
set search_path = ''
as $$
declare
    v_payload jsonb;
    v_handle text := case
        when coalesce(p_username, '') <> '' then '@' || p_username
        else null
    end;
begin
    if p_kind <> 'system' or p_body is null then
        return false;
    end if;

    if p_body like '%' || p_user_id::text || '%' then
        return true;
    end if;

    begin
        v_payload := p_body::jsonb;
    exception when others then
        return false;
    end;

    return (v_payload ->> 'actor_id') = p_user_id::text
        or (v_payload ->> 'member_id') = p_user_id::text
        or (p_display_label is not null and (v_payload ->> 'actor_name') = p_display_label)
        or (p_display_label is not null and (v_payload ->> 'member_name') = p_display_label)
        or (v_handle is not null and (v_payload ->> 'actor_name') = v_handle)
        or (v_handle is not null and (v_payload ->> 'member_name') = v_handle);
end;
$$;

revoke execute on function public.is_system_event_for_user(public.message_kind, text, uuid, text, text) from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. delete_account: security-definer right-to-be-forgotten orchestrator (ADR 0036)
-- ---------------------------------------------------------------------------------------------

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
        select c.id, c.kind
        from public.conversations c
        where exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = c.id
              and cp.user_id = me
        )
        order by c.id
        for update
    loop
        if v_conv.kind = 'direct' or not exists (
            select 1
            from public.conversation_participants cp
            where cp.conversation_id = v_conv.id
              and cp.user_id <> me
        ) then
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
        delete from public.conversation_participants cp
        where cp.conversation_id = v_conv_id
          and cp.user_id = me;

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
    where o.bucket_id = 'avatars'
      and (
          o.owner = me
          or o.owner_id = me::text
          or (storage.foldername(o.name))[1] = me::text
      );

    delete from storage.objects o
    where o.bucket_id = 'sticker-library'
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

    -- Erase push tokens, preferences, sticker backups, reports, blocks, friendships, profile, and auth user.
    delete from public.device_tokens where user_id = me;
    delete from public.notification_preferences where user_id = me;
    delete from public.sticker_pack_items where user_id = me;
    delete from public.sticker_packs where user_id = me;
    delete from public.user_reports where reporter_id = me or reported_id = me;
    delete from public.user_blocks where blocker_id = me or blocked_id = me;
    delete from public.friendships where requester_id = me or addressee_id = me;
    delete from public.conversation_participants where user_id = me;
    delete from public.profiles where id = me;
    delete from auth.users where id = me;
end;
$$;

comment on function public.delete_account(text, text) is
    'Permanently deletes the signed-in user''s account and all associated data after verifying their email and reauthentication OTP code (ADR 0036).';

revoke execute on function public.delete_account(text, text) from public, anon;
grant execute on function public.delete_account(text, text) to authenticated;

notify pgrst, 'reload schema';
