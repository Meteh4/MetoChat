-- A published initial Welcome is a one-way conversation cutover, NOT an enabled MLS session.
-- Until every installation has joined and a verified Commit/application path exists, no old
-- plaintext/stateless-message, raw-media, group-photo or server-side URL-unfurl path may run.
-- This migration intentionally leaves application sends disabled and verify_before_send intact.

-- Birth-mode is immutable. Existing conversations (including emptied former chats) cannot
-- be declared "always encrypted" retroactively: they may already have leaked user content.
-- Only the dedicated creation RPCs below may insert mls_from_creation=true for signed-in users.
alter table public.conversations
    add column mls_from_creation boolean not null default false;
create function public.prevent_mls_birth_mode_change()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.mls_from_creation is distinct from old.mls_from_creation then
        raise exception 'mls_birth_mode_immutable' using errcode = 'ML018';
    end if;
    return new;
end;
$$;
create trigger conversations_mls_birth_mode_immutable
    before update of mls_from_creation on public.conversations
    for each row execute function public.prevent_mls_birth_mode_change();
revoke execute on function public.prevent_mls_birth_mode_change() from public, anon, authenticated;

-- A direct MLS chat is protected before any Welcome, not just after its first message.
-- Reusing a previously opened legacy direct chat is refused even if its rows were deleted.
create function public.create_mls_direct_conversation(p_friend_id uuid)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    pair_key text;
    conversation_id uuid;
    protected_from_birth boolean;
begin
    perform public.require_auth_session();
    if me is null or p_friend_id is null or p_friend_id = me then
        raise exception 'invalid_mls_direct_peer' using errcode = 'ML006';
    end if;
    if public.users_block_each_other(me, p_friend_id) or not exists (
        select 1 from public.friendships f where f.status = 'accepted'
          and least(f.requester_id, f.addressee_id) = least(me, p_friend_id)
          and greatest(f.requester_id, f.addressee_id) = greatest(me, p_friend_id)
    ) then
        raise exception 'mls_peer_unavailable' using errcode = 'ML006';
    end if;
    pair_key := least(me, p_friend_id)::text || ':' || greatest(me, p_friend_id)::text;
    insert into public.conversations(kind, direct_key, created_by, mls_from_creation)
    values ('direct', pair_key, me, true)
    on conflict (direct_key) do nothing returning id into conversation_id;
    if conversation_id is null then
        select c.id, c.mls_from_creation into conversation_id, protected_from_birth
        from public.conversations c where c.direct_key = pair_key for update;
        if not found or not protected_from_birth then
            raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
        end if;
    end if;
    insert into public.conversation_participants(conversation_id, user_id)
    values (conversation_id, me), (conversation_id, p_friend_id)
    on conflict do nothing;
    return conversation_id;
end;
$$;
revoke execute on function public.create_mls_direct_conversation(uuid)
    from public, anon, authenticated;
grant execute on function public.create_mls_direct_conversation(uuid) to authenticated;

-- Group titles are user content, not routing metadata. Do not take a plaintext name or write
-- the legacy member-added system events. A future native MLS payload must carry encrypted
-- title/role changes; until that path exists, these groups remain non-messaging placeholders.
create function public.create_mls_group_conversation(p_member_ids uuid[])
returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    invited_count integer;
    conversation_id uuid;
begin
    perform public.require_auth_session();
    if me is null or p_member_ids is null or exists (
        select 1 from unnest(p_member_ids) selected(user_id) where selected.user_id is null
    ) then
        raise exception 'mls_member_required' using errcode = 'ML017';
    end if;
    select count(distinct selected.user_id)::integer into invited_count
    from unnest(p_member_ids) selected(user_id) where selected.user_id <> me;
    if invited_count not between 1 and 99 then
        raise exception 'mls_member_count_invalid' using errcode = 'ML017';
    end if;
    if exists (
        select 1 from (select distinct selected.user_id
                       from unnest(p_member_ids) selected(user_id)) chosen
        where chosen.user_id <> me and not exists (
            select 1 from public.friendships f where f.status = 'accepted'
              and least(f.requester_id, f.addressee_id) = least(me, chosen.user_id)
              and greatest(f.requester_id, f.addressee_id) = greatest(me, chosen.user_id)
        )
    ) then
        raise exception 'mls_peer_unavailable' using errcode = 'ML006';
    end if;
    insert into public.conversations(kind, title, created_by, mls_from_creation)
    values ('group', null, me, true) returning id into conversation_id;
    insert into public.conversation_participants(conversation_id, user_id, role)
    values (conversation_id, me, 'admin');
    insert into public.conversation_participants(conversation_id, user_id, role)
    select conversation_id, selected.user_id, 'member'
    from (select distinct user_id from unnest(p_member_ids) as member(user_id)) selected
    where selected.user_id <> me;
    return conversation_id;
end;
$$;
revoke execute on function public.create_mls_group_conversation(uuid[])
    from public, anon, authenticated;
grant execute on function public.create_mls_group_conversation(uuid[]) to authenticated;

-- Treat a disabled MLS session as protected too. A missing or disabled session must never be
-- interpreted as permission to downgrade after an initial Welcome or a privileged cutover.
-- VOLATILE is essential: after waiting for the publication row lock, STABLE would still read
-- the caller statement's pre-publication snapshot and permit a concurrent legacy write.
create function public.is_mls_conversation_protected(p_conversation_id uuid)
returns boolean language sql volatile security definer set search_path = '' as $$
    select exists (
        select 1 from public.conversations c
        where c.id = p_conversation_id and c.mls_from_creation
    ) or exists (
        select 1 from public.mls_initial_welcomes w
        where w.conversation_id = p_conversation_id
    ) or exists (
        select 1 from public.mls_conversation_sessions s
        where s.conversation_id = p_conversation_id
    );
$$;
revoke execute on function public.is_mls_conversation_protected(uuid)
    from public, anon, authenticated;
grant execute on function public.is_mls_conversation_protected(uuid) to service_role;

-- The old triggers only checked enabled=true. Keep their existing erasure/metadata exemptions,
-- but lock the conversation BEFORE checking for either a pending Welcome or an MLS session.
-- Publication takes FOR UPDATE on that same row: a concurrent legacy insert either precedes
-- publication (which then rejects legacy history) or sees the committed Welcome and fails.
create or replace function public.reject_non_mls_user_message()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if tg_op = 'UPDATE' then
        if new.deleted_at is not null and new.body is null and new.ciphertext is null and
            new.nonce is null and new.sender_key_id is null and new.latitude is null and
            new.longitude is null and new.location_label is null and new.link_preview is null and
            new.reply_to_id is null
        then
            return new;
        end if;
        if new.body is not distinct from old.body and
            new.ciphertext is not distinct from old.ciphertext and
            new.nonce is not distinct from old.nonce and
            new.sender_key_id is not distinct from old.sender_key_id and
            new.signature is not distinct from old.signature and
            new.group_epoch is not distinct from old.group_epoch and
            new.kind is not distinct from old.kind and
            new.is_encrypted is not distinct from old.is_encrypted and
            new.latitude is not distinct from old.latitude and
            new.longitude is not distinct from old.longitude and
            new.location_label is not distinct from old.location_label and
            new.link_preview is not distinct from old.link_preview and
            new.reply_to_id is not distinct from old.reply_to_id
        then
            return new;
        end if;
        -- A message edit holds its row already. NOWAIT avoids a lock inversion with an
        -- initializer holding the conversation and waiting for a reply/message FK.
        perform 1 from public.conversations c where c.id = new.conversation_id
            for no key update of c nowait;
    else
        perform 1 from public.conversations c where c.id = new.conversation_id
            for no key update of c;
    end if;
    if public.is_mls_conversation_protected(new.conversation_id) then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;

create or replace function public.reject_non_mls_attachment()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    conversation uuid;
begin
    select m.conversation_id into conversation from public.messages m where m.id = new.message_id;
    -- Both INSERT and UPDATE can start with a message-row lock. Do not wait behind a
    -- simultaneous initial Welcome or session cutover while holding that lock.
    perform 1 from public.conversations c where c.id = conversation
        for no key update of c nowait;
    if public.is_mls_conversation_protected(conversation) then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;

-- Storage RLS must lock the same conversation row as publication. A STABLE, unlocked policy
-- check could allow a raw upload after a Welcome via a concurrent transaction snapshot.
create or replace function public.legacy_chat_media_allowed(p_conversation_id uuid)
returns boolean language plpgsql volatile security definer set search_path = '' as $$
begin
    perform 1 from public.conversations c where c.id = p_conversation_id for share of c;
    if not found then
        return false;
    end if;
    return public.is_conversation_participant(p_conversation_id)
        and not public.is_mls_conversation_protected(p_conversation_id);
end;
$$;

create or replace function public.reject_unencrypted_mls_group_photo()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.group_photo_path is not null and
        new.group_photo_path is distinct from old.group_photo_path and
        public.is_mls_conversation_protected(new.id)
    then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;

-- The old group-name RPC stores a plaintext user-chosen title and writes legacy system events.
-- A protected group needs a separate encrypted metadata path, not that RPC with a new label.
create function public.reject_unencrypted_mls_group_title()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if new.title is not null and new.title is distinct from old.title and
        public.is_mls_conversation_protected(new.id)
    then
        raise exception 'mls_required' using errcode = 'ML012';
    end if;
    return new;
end;
$$;
create trigger conversations_mls_group_title_guard
    before update of title on public.conversations
    for each row execute function public.reject_unencrypted_mls_group_title();
revoke execute on function public.reject_unencrypted_mls_group_title()
    from public, anon, authenticated;

-- Initial MLS groups must be born without legacy user content. Otherwise an old client could
-- send plaintext immediately before publication and leave mixed, server-readable history.
-- Even a deleted/tombstoned message, plaintext group title or orphaned raw upload is
-- disallowed. The caller already holds the conversation FOR UPDATE; the legacy message and
-- Storage policies lock this row.
create function public.reject_mls_welcome_with_legacy_content()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if not exists (
        select 1 from public.conversations c
        where c.id = new.conversation_id and c.mls_from_creation
    ) or exists (select 1 from public.messages m where m.conversation_id = new.conversation_id)
        or exists (
            select 1 from storage.objects o
            where o.bucket_id = 'chat-media'
              and o.name like new.conversation_id::text || '/%'
        )
        or exists (
            select 1 from public.conversations c
            where c.id = new.conversation_id and
                (c.group_photo_path is not null or c.title is not null)
        )
    then
        raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
    end if;
    return new;
end;
$$;
create trigger mls_initial_welcomes_no_legacy_content
    before insert on public.mls_initial_welcomes
    for each row execute function public.reject_mls_welcome_with_legacy_content();
revoke execute on function public.reject_mls_welcome_with_legacy_content()
    from public, anon, authenticated;

-- Until an ordered Commit transport exists, no privileged session row may sidestep a
-- published initial Welcome or invent an epoch > 1. This is ONLY a structural check: SQL
-- cannot verify that the ciphertext or any claimed native device state is authentic.
create function public.require_mls_initial_welcome_for_session()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    initial public.mls_initial_welcomes%rowtype;
begin
    select w.* into initial from public.mls_initial_welcomes w
    join public.conversations c on c.id = w.conversation_id and c.mls_from_creation
    where w.conversation_id = new.conversation_id;
    if not found or new.group_id is distinct from initial.group_id or
        new.epoch is distinct from 1 or
        new.membership_revision is distinct from initial.membership_revision or
        new.roster is distinct from initial.roster
    then
        raise exception 'mls_bootstrap_unavailable' using errcode = 'ML024';
    end if;
    return new;
end;
$$;
create trigger mls_conversation_session_initial_welcome_guard
    before insert or update on public.mls_conversation_sessions
    for each row execute function public.require_mls_initial_welcome_for_session();
revoke execute on function public.require_mls_initial_welcome_for_session()
    from public, anon, authenticated;

comment on function public.is_mls_conversation_protected(uuid) is
    'Server-side downgrade check from MLS-only creation onward, including pending Welcome and disabled sessions; not proof of native MLS activation.';
notify pgrst, 'reload schema';
