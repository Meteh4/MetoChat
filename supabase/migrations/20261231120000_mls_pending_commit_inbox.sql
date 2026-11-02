-- One owner/device can have pending Commits across many closed chats. Do not scan all
-- recipients on each foreground tick; acknowledged records are excluded from this index.
create index mls_pending_commit_recipient_inbox_idx
    on public.mls_epoch_commit_recipients(user_id, device_id, conversation_id, from_epoch)
    where acknowledged_at is null;

-- A retained installation must see a pending Commit even when its chat is not open. This
-- read-only, per-device inbox contains ONLY routing metadata; the product fetches the ordered
-- wire separately and ACKs it ONLY after the native OpenMLS/SQLCipher transition. It never
-- approves an identity, advances an epoch or grants an unverified application send.
create function public.get_mls_pending_commit_inbox(
    p_recipient_device_id text, p_before_created_at timestamptz default null,
    p_before_commit_id uuid default null, p_limit integer default 50
) returns table (conversation_id uuid, commit_id uuid, created_at timestamptz,
    delivery_order bigint)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    own_key text;
begin
    if p_recipient_device_id is null or
        p_recipient_device_id !~ '^[A-Za-z0-9_-]{8,128}$' or
        p_limit is null or p_limit not between 1 and 100 or
        (p_before_created_at is null) <> (p_before_commit_id is null)
    then raise exception 'invalid_mls_commit_page' using errcode = 'ML026'; end if;
    select d.signature_key into own_key from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_recipient_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found or own_key is null then
        raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    return query
    select c.conversation_id, c.commit_id, c.created_at, c.delivery_order
    from public.mls_epoch_commit_recipients r
    join public.mls_epoch_commits c on c.conversation_id = r.conversation_id
        and c.from_epoch = r.from_epoch
    join public.conversation_participants cp on cp.conversation_id = c.conversation_id
        and cp.user_id = me
    join public.mls_conversation_sessions s on s.conversation_id = c.conversation_id
        and s.enabled and s.group_id = c.group_id and s.epoch = c.from_epoch
        and s.membership_revision = c.from_membership_revision and s.roster = c.from_roster
    where r.user_id = me and r.device_id = p_recipient_device_id
      and r.acknowledged_at is null and c.activated_at is null
      and c.delivery_order > cp.mls_join_delivery_order
      and c.to_roster @> pg_catalog.jsonb_build_array(pg_catalog.jsonb_build_object(
          'user_id', me, 'device_id', p_recipient_device_id, 'signature_key', own_key))
      and (p_before_created_at is null or
          (c.created_at, c.commit_id) < (p_before_created_at, p_before_commit_id))
    order by c.created_at desc, c.commit_id desc limit p_limit;
end;
$$;
revoke execute on function public.get_mls_pending_commit_inbox(text,timestamptz,uuid,integer)
    from public, anon, authenticated;
grant execute on function public.get_mls_pending_commit_inbox(text,timestamptz,uuid,integer)
    to authenticated;
