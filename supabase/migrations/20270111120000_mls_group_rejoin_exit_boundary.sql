-- A real re-invitation clears the active leave request, but a device can crash between its
-- successful server exit and recording that fact locally. Retain the former membership's
-- exact epoch boundary separately from live consent. This is metadata, not an MLS wire, key,
-- authorization to read the intervening epochs, or permission to bypass a signed Welcome.
create table public.mls_group_exit_history (
    conversation_id uuid not null references public.conversations(id) on delete cascade,
    member_id uuid not null references public.profiles(id) on delete cascade,
    from_epoch bigint not null check (from_epoch > 0),
    from_revision integer not null check (from_revision > 0),
    from_roster jsonb not null check (jsonb_typeof(from_roster) = 'array'),
    left_at timestamptz not null,
    primary key (conversation_id, member_id, from_epoch)
);
create index mls_group_exit_history_member_idx
    on public.mls_group_exit_history(member_id, conversation_id, from_epoch desc);
alter table public.mls_group_exit_history enable row level security;
revoke all on table public.mls_group_exit_history from public, anon, authenticated;

-- Preserve immediate exits already recorded by the preceding migration. Terminal shutdown
-- cannot be rejoined; older peer-removals without a surviving, exact exit record fail closed.
insert into public.mls_group_exit_history(
    conversation_id, member_id, from_epoch, from_revision, from_roster, left_at)
select conversation_id, member_id, from_epoch, from_revision, from_roster, left_at
from public.mls_group_immediate_leaves;

create function public.record_mls_group_exit_history()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    insert into public.mls_group_exit_history(
        conversation_id, member_id, from_epoch, from_revision, from_roster, left_at)
    values (new.conversation_id, new.member_id, new.from_epoch, new.from_revision,
        new.from_roster, new.left_at);
    return null;
end;
$$;
create trigger mls_group_immediate_leave_history
    after insert on public.mls_group_immediate_leaves
    for each row execute function public.record_mls_group_exit_history();
revoke execute on function public.record_mls_group_exit_history()
    from public, anon, authenticated;

-- Return only the signed-in owner's former server membership boundary for the EXACT still-
-- pending Welcome delivered to this active device and one-time package. It must be later
-- than the exit, with a genuine intervening epoch/revision change and an unchanged signer.
-- The native store independently checks its earlier group, cursor, pins, the full signed MLS
-- tree, KeyPackage and gap. A relay claim alone never overwrites an active MLS group.
create function public.get_mls_group_rejoin_exit_boundary(
    p_recipient_device_id text, p_conversation_id uuid, p_commit_id uuid, p_package_ref text
) returns table (from_epoch bigint, from_membership_revision integer)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    signer text;
begin
    if p_recipient_device_id is null or
        p_recipient_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_conversation_id is null or p_commit_id is null or p_package_ref is null or
        p_package_ref !~ '^[A-Za-z0-9+/]{43}=$'
    then raise exception 'invalid_mls_welcome' using errcode = 'ML030'; end if;
    select d.signature_key into signer from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = d.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversations c
    join public.conversation_participants cp on cp.conversation_id = c.id
        and cp.user_id = me
    join public.mls_conversation_sessions s on s.conversation_id = c.id and s.enabled
    where c.id = p_conversation_id and c.kind = 'group' and c.mls_from_creation;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    return query select h.from_epoch, h.from_revision
    from public.mls_epoch_commits e
    join public.mls_epoch_welcome_recipients r
        on r.conversation_id = e.conversation_id and r.from_epoch = e.from_epoch
    join public.mls_group_exit_history h
        on h.conversation_id = e.conversation_id and h.member_id = me
    where e.conversation_id = p_conversation_id and e.commit_id = p_commit_id
      and r.user_id = me and r.device_id = p_recipient_device_id
      and r.package_ref = p_package_ref and r.acknowledged_at is null
      and e.welcome_wire is not null and e.to_epoch = e.from_epoch + 1
      and e.from_epoch > h.from_epoch and
          e.from_membership_revision > h.from_revision
      and h.from_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', signer))
      and not e.from_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id))
      and e.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', signer))
      and public.current_mls_wire_roster(p_conversation_id) = e.to_roster
    order by h.from_epoch desc limit 1;
end;
$$;
revoke execute on function public.get_mls_group_rejoin_exit_boundary(text,uuid,uuid,text)
    from public, anon, authenticated;
grant execute on function public.get_mls_group_rejoin_exit_boundary(text,uuid,uuid,text)
    to authenticated;
