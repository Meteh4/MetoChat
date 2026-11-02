-- Atomically claim the COMPLETE target installation set of ONE reserved MLS Commit.
-- If a later device has no package, PostgreSQL rolls back every earlier claim in this RPC;
-- the native author keeps its SAME durable Commit ID and can retry after replenishment.
-- This is server authorization/availability, NOT an MLS signature or independent identity proof.
-- Existing individual claims remain for a single target and backwards compatibility; an old
-- client can still make partial claims, so deployment requires a protocol-version cutover.

create function public.claim_mls_epoch_key_packages(
    p_sender_device_id text, p_conversation_id uuid, p_commit_id uuid,
    p_from_epoch bigint, p_targets jsonb
) returns table (
    package_ref text, key_package text, expires_at timestamptz,
    signature_key text, credential_identity text, revision bigint
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    predecessor jsonb;
    live_roster jsonb;
    required_targets jsonb;
    device jsonb;
    claimed record;
begin
    if p_commit_id is null or p_from_epoch is null or p_from_epoch < 1 or
        p_sender_device_id is null or pg_catalog.jsonb_typeof(p_targets) is distinct from 'array' or
        pg_catalog.jsonb_array_length(p_targets) not between 2 and 256
    then raise exception 'invalid_mls_commit' using errcode = 'ML030'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    perform 1 from public.conversation_participants cp
    where cp.conversation_id = p_conversation_id and cp.user_id = me;
    if not found then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select s.roster into predecessor from public.mls_conversation_sessions s
    join public.conversations c on c.id = s.conversation_id
    where s.conversation_id = p_conversation_id and s.enabled and s.epoch = p_from_epoch
    for share of s, c;
    if not found or pg_catalog.jsonb_typeof(predecessor) is distinct from 'array'
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    live_roster := public.current_mls_wire_roster(p_conversation_id);
    if pg_catalog.jsonb_typeof(live_roster) is distinct from 'array' or
        pg_catalog.jsonb_array_length(live_roster) > 256 or
        -- A replaced retained signer cannot be silently treated as a new target.
        exists (select 1 from pg_catalog.jsonb_array_elements(live_roster) live
            join pg_catalog.jsonb_array_elements(predecessor) previous
              on live ->> 'user_id' = previous ->> 'user_id' and
                 live ->> 'device_id' = previous ->> 'device_id'
            where live ->> 'signature_key' is distinct from previous ->> 'signature_key' or
                live ->> 'credential_identity' is distinct from previous ->> 'credential_identity')
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select coalesce(pg_catalog.jsonb_agg(live order by live ->> 'user_id',
        live ->> 'device_id'), '[]'::jsonb) into required_targets
    from pg_catalog.jsonb_array_elements(live_roster) live
    where not exists (select 1 from pg_catalog.jsonb_array_elements(predecessor) previous
        where previous ->> 'user_id' = live ->> 'user_id' and
            previous ->> 'device_id' = live ->> 'device_id');
    if p_targets is distinct from required_targets
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;

    -- No exception handlers or partial-return paths: any failed target rolls the ENTIRE RPC
    -- transaction back, including earlier one-time claims and their Commit-ID bindings.
    for device in select value from pg_catalog.jsonb_array_elements(p_targets) value loop
        select p.* into claimed from public.claim_mls_epoch_key_package(
            p_sender_device_id, p_conversation_id, p_commit_id, p_from_epoch,
            (device ->> 'user_id')::uuid, device ->> 'device_id',
            (device ->> 'revision')::bigint, device ->> 'signature_key') p;
        if not found then raise exception 'mls_package_unavailable' using errcode = 'ML005'; end if;
        package_ref := claimed.package_ref;
        key_package := claimed.key_package;
        expires_at := claimed.expires_at;
        signature_key := claimed.signature_key;
        credential_identity := claimed.credential_identity;
        revision := claimed.revision;
        return next;
    end loop;
    if public.current_mls_wire_roster(p_conversation_id) is distinct from live_roster
    then raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
end;
$$;
revoke execute on function public.claim_mls_epoch_key_packages(text,uuid,uuid,bigint,jsonb)
    from public, anon, authenticated;
grant execute on function public.claim_mls_epoch_key_packages(text,uuid,uuid,bigint,jsonb)
    to authenticated;
