-- Copyright MetoChat contributors.
-- Notifications: device registrations, per-user preferences, per-conversation mute and the push
-- dispatch hook (ADR 0013).
--
-- Design notes:
-- * The client never sends pushes itself: `send_message`, `send_friend_request` and group membership
--   changes run inside the database, so the triggers below know exactly when something happened.
--   They only forward identifiers to the `send-push` Edge Function through `pg_net`; every decision
--   (who is a participant, who muted the chat, which devices to target, what the notification says)
--   is made there with the service role.
-- * Delivery is best effort. A missing configuration, a sleeping Edge Function or a push provider
--   outage must never fail the write that triggered the notification, so the trigger functions
--   swallow every error (the request and its answer stay visible in `net._http_response`).
-- * `device_tokens` holds one row per app installation. Android installations are identified by the
--   Firebase Installation ID (FID) of Firebase Cloud Messaging, iOS installations by the APNs device
--   token (hex). A token belongs to the signed-in account that registered it and is deleted on
--   sign-out, so a second account on the same device never receives the first one's messages.
-- * Mute is a per-participant instant (`conversation_participants.muted_until`), not a boolean:
--   "mute for 8 hours" needs no cleanup job, and a far-future value means "always".
-- * New error codes (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--     MC020 invalid_device_token

-- ---------------------------------------------------------------------------------------------
-- 1. Device registrations
-- ---------------------------------------------------------------------------------------------

create table public.device_tokens (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    -- 'desktop' is listed for completeness: desktop installations have no OS push channel yet.
    platform text not null check (platform in ('android', 'ios', 'desktop')),
    -- FCM installation id (Android) or APNs device token (iOS), hex where the platform uses hex.
    token text not null check (char_length(token) between 8 and 4096),
    -- Bumped on every registration; tokens nobody refreshed for a long time are dropped by the sender.
    created_at timestamptz not null default now(),
    updated_at timestamptz not null default now(),
    -- An installation has one row: re-registering replaces the owner (the device changed hands).
    constraint device_tokens_platform_token_key unique (platform, token)
);

comment on table public.device_tokens is
    'Push registrations of the signed-in account. One row per app installation; written by the app.';

create index device_tokens_user_id_idx on public.device_tokens (user_id);

alter table public.device_tokens enable row level security;

revoke all on public.device_tokens from public, anon;
grant select, insert, update, delete on public.device_tokens to authenticated;

create policy "Users can read their own devices"
    on public.device_tokens for select
    to authenticated
    using (user_id = (select auth.uid()));

create policy "Users can register their own devices"
    on public.device_tokens for insert
    to authenticated
    with check (user_id = (select auth.uid()));

create policy "Users can refresh their own devices"
    on public.device_tokens for update
    to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

create policy "Users can remove their own devices"
    on public.device_tokens for delete
    to authenticated
    using (user_id = (select auth.uid()));

-- Registers (or moves) the push target of this installation for the current user. Called after
-- sign-in, when the platform hands over a new target and when the permission is granted; calling it
-- again with the same token only bumps `updated_at`.
create function public.register_device_token(p_platform text, p_token text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    normalized_platform text := lower(btrim(coalesce(p_platform, '')));
    normalized_token text := btrim(coalesce(p_token, ''));
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if normalized_platform not in ('android', 'ios', 'desktop')
        or char_length(normalized_token) not between 8 and 4096 then
        raise exception 'invalid_device_token' using errcode = 'MC020';
    end if;

    insert into public.device_tokens (user_id, platform, token)
    values (me, normalized_platform, normalized_token)
    on conflict on constraint device_tokens_platform_token_key do update
        set user_id = excluded.user_id,
            updated_at = now();
end;
$$;

-- Removes a push target, e.g. on sign-out, when the permission is revoked or when the platform
-- retires the token. Unknown tokens are ignored: unregistering is idempotent.
create function public.unregister_device_token(p_token text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    normalized_token text := btrim(coalesce(p_token, ''));
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if char_length(normalized_token) < 8 then
        return;
    end if;

    delete from public.device_tokens
    where token = normalized_token
      and user_id = me;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 2. Notification preferences
-- ---------------------------------------------------------------------------------------------

create table public.notification_preferences (
    user_id uuid primary key references public.profiles (id) on delete cascade,
    -- Direct messages and group messages are separate switches: most people want fewer groups.
    messages_enabled boolean not null default true,
    groups_enabled boolean not null default true,
    friend_requests_enabled boolean not null default true,
    -- Off: the notification says "New message" without the text.
    preview_enabled boolean not null default true,
    updated_at timestamptz not null default now()
);

comment on table public.notification_preferences is
    'Per-user push switches. A missing row means every default (all enabled, previews on).';

alter table public.notification_preferences enable row level security;

revoke all on public.notification_preferences from public, anon;
grant select, insert, update on public.notification_preferences to authenticated;

create policy "Users can read their own notification preferences"
    on public.notification_preferences for select
    to authenticated
    using (user_id = (select auth.uid()));

create policy "Users can create their own notification preferences"
    on public.notification_preferences for insert
    to authenticated
    with check (user_id = (select auth.uid()));

create policy "Users can update their own notification preferences"
    on public.notification_preferences for update
    to authenticated
    using (user_id = (select auth.uid()))
    with check (user_id = (select auth.uid()));

-- Returns the preferences of the current user, materializing the defaults on first read so the app
-- always has a row to show (and a place to write into).
create function public.get_notification_preferences()
returns public.notification_preferences
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    stored public.notification_preferences;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    insert into public.notification_preferences (user_id)
    values (me)
    on conflict (user_id) do nothing;

    select * into stored
    from public.notification_preferences
    where user_id = me;

    return stored;
end;
$$;

create function public.set_notification_preferences(
    p_messages_enabled boolean,
    p_groups_enabled boolean,
    p_friend_requests_enabled boolean,
    p_preview_enabled boolean
)
returns public.notification_preferences
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.notification_preferences;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    insert into public.notification_preferences (
        user_id, messages_enabled, groups_enabled, friend_requests_enabled, preview_enabled, updated_at
    )
    values (
        me,
        coalesce(p_messages_enabled, true),
        coalesce(p_groups_enabled, true),
        coalesce(p_friend_requests_enabled, true),
        coalesce(p_preview_enabled, true),
        now()
    )
    on conflict (user_id) do update
        set messages_enabled = excluded.messages_enabled,
            groups_enabled = excluded.groups_enabled,
            friend_requests_enabled = excluded.friend_requests_enabled,
            preview_enabled = excluded.preview_enabled,
            updated_at = now()
    returning * into saved;

    return saved;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 3. Per-conversation mute
-- ---------------------------------------------------------------------------------------------

alter table public.conversation_participants
    add column muted_until timestamptz;

comment on column public.conversation_participants.muted_until is
    'While in the future, notifications of this conversation are suppressed for that participant.';

-- Mutes the conversation until the given instant, or unmutes it with NULL. Muting a conversation
-- never hides messages: only the push is suppressed.
create function public.set_conversation_muted(p_conversation_id uuid, p_muted_until timestamptz)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    update public.conversation_participants
    set muted_until = p_muted_until
    where conversation_id = p_conversation_id
      and user_id = me;

    if not found then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
end;
$$;

-- ---------------------------------------------------------------------------------------------
-- 4. Chat list with the mute state
-- ---------------------------------------------------------------------------------------------

-- Both list RPCs gain `muted_until`, so a chat list can show muted conversations and the chat
-- screen knows the state without another round trip. The return type changes, hence drop + create.

drop function public.get_my_conversations(uuid, timestamptz, uuid, integer);

create function public.get_my_conversations(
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
    -- Text, caption or location name, shortened to 200 characters.
    last_message_body text,
    last_message_attachment_count integer,
    last_message_file_name text,
    last_message_duration_ms integer,
    last_message_created_at timestamptz,
    unread_count integer,
    last_message_deleted boolean,
    muted_until timestamptz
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
            mine.muted_until as my_muted_until
        from public.conversation_participants mine
        join public.conversations c on c.id = mine.conversation_id and c.kind = 'direct'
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
        p.id,
        p.username,
        p.display_name,
        p.avatar_url,
        other.last_read_at,
        last_message.id,
        last_message.sender_id,
        last_message.kind,
        last_message.body,
        last_message.attachment_count,
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        c.my_muted_until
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
            files.duration_ms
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
    order by c.activity_at desc, c.id desc;
$$;

drop function public.get_my_group_conversations(uuid, timestamptz, uuid, integer);

create function public.get_my_group_conversations(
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
    current_user_role text,
    participants jsonb,
    muted_until timestamptz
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
        last_message.attachment_count,
        last_message.file_name,
        last_message.duration_ms,
        last_message.created_at,
        unread.total,
        coalesce(last_message.is_deleted, false),
        'group'::text,
        conversation.title,
        c.my_role,
        members.participants,
        c.my_muted_until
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
            files.duration_ms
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
                    'role', participant.role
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

-- ---------------------------------------------------------------------------------------------
-- 5. Push dispatch
-- ---------------------------------------------------------------------------------------------

-- pg_net (HTTP from the database) and Vault (the edge-function URL and its shared secret) are
-- installed on hosted projects. Local stacks without them keep working: the triggers below then
-- simply find no configuration and do nothing.
do $$
begin
    create extension if not exists pg_net with schema extensions;
exception when others then
    raise warning 'pg_net is not available; push notifications stay disabled: %', sqlerrm;
end;
$$;

do $$
begin
    create extension if not exists supabase_vault with schema vault;
exception when others then
    raise warning 'Vault is not available; push notifications stay disabled: %', sqlerrm;
end;
$$;

-- Posts an event to the `send-push` Edge Function. The URL and the shared secret live in Vault
-- (`notification_push_url`, `notification_push_secret`), never in the database schema:
--
--     select vault.create_secret('https://<project-ref>.supabase.co/functions/v1/send-push',
--                                'notification_push_url');
--     select vault.create_secret('<random value, same as the function secret>', 'notification_push_secret');
--
-- Until both secrets exist this returns immediately, so installations that do not use push are
-- unaffected. The request is asynchronous (pg_net queue); the answer is in `net._http_response`.
create function public.dispatch_notification_push(p_event jsonb)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    endpoint text;
    secret text;
begin
    select decrypted_secret into endpoint
    from vault.decrypted_secrets
    where name = 'notification_push_url';

    select decrypted_secret into secret
    from vault.decrypted_secrets
    where name = 'notification_push_secret';

    if endpoint is null or secret is null then
        return;
    end if;

    perform net.http_post(
        url := endpoint,
        headers := jsonb_build_object(
            'Content-Type', 'application/json',
            'x-metochat-push-secret', secret
        ),
        body := p_event,
        timeout_milliseconds := 5000
    );
exception when others then
    -- Never fail the write that triggered the notification.
    raise warning 'dispatch_notification_push(%) failed: %', p_event ->> 'type', sqlerrm;
end;
$$;

revoke execute on function public.dispatch_notification_push(jsonb) from public, anon, authenticated;

-- New message: the function looks up the participants, their devices and their preferences.
create function public.handle_message_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    perform public.dispatch_notification_push(
        jsonb_build_object(
            'type', 'message',
            'conversation_id', new.conversation_id,
            'message_id', new.id,
            'sender_id', new.sender_id
        )
    );
    return null;
end;
$$;

create trigger messages_after_insert_notify
    after insert on public.messages
    for each row execute function public.handle_message_notification();

revoke execute on function public.handle_message_notification() from public, anon, authenticated;

-- New friend request: only the pending request notifies; accepting it is answered in the app.
create function public.handle_friend_request_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if new.status <> 'pending' then
        return null;
    end if;

    perform public.dispatch_notification_push(
        jsonb_build_object(
            'type', 'friend_request',
            'friendship_id', new.id,
            'requester_id', new.requester_id,
            'addressee_id', new.addressee_id
        )
    );
    return null;
end;
$$;

create trigger friendships_after_insert_notify
    after insert on public.friendships
    for each row execute function public.handle_friend_request_notification();

revoke execute on function public.handle_friend_request_notification() from public, anon, authenticated;

-- Added to a group: the new member hears about it even when they are not in the app.
create function public.handle_group_membership_notification()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    is_group boolean;
begin
    select c.kind = 'group' into is_group
    from public.conversations c
    where c.id = new.conversation_id;

    if not coalesce(is_group, false) then
        return null;
    end if;

    perform public.dispatch_notification_push(
        jsonb_build_object(
            'type', 'group_member_added',
            'conversation_id', new.conversation_id,
            'member_id', new.user_id,
            'actor_id', auth.uid()
        )
    );
    return null;
end;
$$;

create trigger conversation_participants_after_insert_notify
    after insert on public.conversation_participants
    for each row execute function public.handle_group_membership_notification();

revoke execute on function public.handle_group_membership_notification() from public, anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 6. Badge counter
-- ---------------------------------------------------------------------------------------------

-- Unread messages of one account, capped, for the app icon badge. Called by the `send-push`
-- function with the service role; the app itself never needs it (the chat list knows the count).
create function public.get_unread_message_count(p_user_id uuid)
returns integer
language sql
stable
security definer
set search_path = ''
as $$
    select least(
        coalesce(sum(unread.total), 0),
        99
    )::integer
    from public.conversation_participants participant
    cross join lateral (
        select count(*)::integer as total
        from (
            select 1
            from public.messages m
            where m.conversation_id = participant.conversation_id
              and m.sender_id <> participant.user_id
              and m.deleted_at is null
              and (participant.last_read_at is null or m.created_at > participant.last_read_at)
              and (participant.cleared_at is null or m.created_at > participant.cleared_at)
            limit 100
        ) unread_messages
    ) unread
    where participant.user_id = p_user_id;
$$;

-- ---------------------------------------------------------------------------------------------
-- 7. Privileges: RPCs are for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.register_device_token(text, text) from public, anon;
revoke execute on function public.unregister_device_token(text) from public, anon;
revoke execute on function public.get_notification_preferences() from public, anon;
revoke execute on function public.set_notification_preferences(boolean, boolean, boolean, boolean) from public, anon;
revoke execute on function public.set_conversation_muted(uuid, timestamptz) from public, anon;
revoke execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) from public, anon;
revoke execute on function public.get_unread_message_count(uuid) from public, anon, authenticated;

grant execute on function public.register_device_token(text, text) to authenticated;
grant execute on function public.unregister_device_token(text) to authenticated;
grant execute on function public.get_notification_preferences() to authenticated;
grant execute on function public.set_notification_preferences(boolean, boolean, boolean, boolean) to authenticated;
grant execute on function public.set_conversation_muted(uuid, timestamptz) to authenticated;
grant execute on function public.get_my_conversations(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.get_my_group_conversations(uuid, timestamptz, uuid, integer) to authenticated;
grant execute on function public.get_unread_message_count(uuid) to service_role;

notify pgrst, 'reload schema';
