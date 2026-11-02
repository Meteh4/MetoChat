-- An admin role is server-visible authorization metadata, not a group member/device change.
-- It needs no MLS epoch rotation, but must never write a legacy system message, accept a
-- plaintext title, or race an unactivated membership Commit. The old set_group_member_role
-- RPC remains revoked for authenticated clients. Group content/identity verification remains
-- a separate native MLS responsibility; a role receipt never permits application sends.
create function public.require_mls_group_role_mutation()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    protected boolean;
begin
    if new.role is not distinct from old.role then return new; end if;
    select c.mls_from_creation into protected from public.conversations c
    where c.id = old.conversation_id;
    if protected and pg_catalog.current_setting('metochat.mls_group_role', true) is distinct from
        old.conversation_id::text || ':' || old.user_id::text || ':' || new.role
    then raise exception 'mls_group_role_rpc_required' using errcode = 'ML039'; end if;
    return new;
end;
$$;
create trigger conversation_participants_mls_role_guard
    before update of role on public.conversation_participants
    for each row execute function public.require_mls_group_role_mutation();
revoke execute on function public.require_mls_group_role_mutation()
    from public, anon, authenticated;

create function public.set_mls_group_member_role(
    p_sender_device_id text, p_conversation_id uuid, p_target_id uuid, p_role text
) returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    actor_role text;
    target_role text;
    author_key text;
begin
    if p_sender_device_id is null or p_sender_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_target_id is null or p_role is null or p_role not in ('admin', 'member')
    then raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation
    for update;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.epoch < 1 or
        current_revision is distinct from state.membership_revision or
        exists (select 1 from public.mls_epoch_commits e
            where e.conversation_id = p_conversation_id and e.activated_at is null) or
        exists (select 1 from public.mls_group_removal_intents r
            where r.conversation_id = p_conversation_id and r.from_epoch = state.epoch) or
        exists (select 1 from public.mls_group_addition_intents a
            where a.conversation_id = p_conversation_id and a.from_epoch = state.epoch)
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    select d.signature_key into author_key from public.mls_device_directory d
    where d.user_id = me and d.device_id = p_sender_device_id;
    if not state.roster @> jsonb_build_array(jsonb_build_object('user_id', me,
        'device_id', p_sender_device_id, 'signature_key', author_key)) or
        public.current_mls_wire_roster(p_conversation_id) is distinct from state.roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select cp.role into actor_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if actor_role is distinct from 'admin' or p_target_id = me
    then raise exception 'group_permission_denied' using errcode = 'MC013'; end if;
    select cp.role into target_role from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id for update;
    if not found or not state.roster @> jsonb_build_array(jsonb_build_object('user_id', p_target_id))
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    if target_role = p_role then return true; end if; -- Exact retry; no second signal.
    if target_role = 'admin' and p_role = 'member' and
        (select count(*) from public.conversation_participants cp
         where cp.conversation_id = p_conversation_id and cp.role = 'admin') <= 1
    then raise exception 'group_last_administrator' using errcode = 'MC014'; end if;
    perform pg_catalog.set_config('metochat.mls_group_role',
        p_conversation_id::text || ':' || p_target_id::text || ':' || p_role, true);
    update public.conversation_participants cp set role = p_role
    where cp.conversation_id = p_conversation_id and cp.user_id = p_target_id;
    return true;
end;
$$;
revoke execute on function public.set_mls_group_member_role(text,uuid,uuid,text)
    from public, anon, authenticated;
grant execute on function public.set_mls_group_member_role(text,uuid,uuid,text)
    to authenticated;
