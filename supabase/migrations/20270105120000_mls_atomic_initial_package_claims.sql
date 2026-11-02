-- Claim every other installation's one-time KeyPackage for ONE initial Welcome atomically.
-- The exact current roster (minus the sender) is required in canonical order. A missing or
-- expired package rolls back ALL claims, so a durable bootstrap ID is retryable after refill.
-- The relay does not authenticate MLS bytes or grant independent device-identity approval.
-- Older single-target claim RPCs remain for compatibility; they cannot guarantee batch atomicity.

create function public.claim_mls_initial_key_packages(
    p_sender_device_id text, p_conversation_id uuid, p_bootstrap_id uuid, p_targets jsonb
) returns table (
    package_ref text, key_package text, expires_at timestamptz,
    signature_key text, credential_identity text, revision bigint
)
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    live_roster jsonb;
    required_targets jsonb;
    target jsonb;
    claimed record;
begin
    if p_bootstrap_id is null or p_sender_device_id is null or
        pg_catalog.jsonb_typeof(p_targets) is distinct from 'array' or
        pg_catalog.jsonb_array_length(p_targets) not between 2 and 255
    then raise exception 'invalid_mls_welcome' using errcode = 'ML020'; end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    -- The original single-target RPC also locks this row before inspecting each recipient.
    -- Hold it for the entire batch, including roster comparison and all one-time claims.
    perform 1 from public.conversations c where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    live_roster := public.current_mls_wire_roster(p_conversation_id);
    if pg_catalog.jsonb_typeof(live_roster) is distinct from 'array' or
        pg_catalog.jsonb_array_length(live_roster) not between 3 and 256 or
        exists (select 1 from pg_catalog.jsonb_array_elements(live_roster) member
            where member ->> 'device_id' is null or
                member ->> 'signature_key' is null or
                member ->> 'credential_identity' is null) or
        (select pg_catalog.count(*) from pg_catalog.jsonb_array_elements(live_roster) member
            where member ->> 'user_id' = me::text and
                member ->> 'device_id' = p_sender_device_id) <> 1
    then raise exception 'mls_device_not_enrolled' using errcode = 'ML011'; end if;
    select coalesce(pg_catalog.jsonb_agg(member order by member ->> 'user_id',
        member ->> 'device_id'), '[]'::jsonb) into required_targets
    from pg_catalog.jsonb_array_elements(live_roster) member
    where member ->> 'user_id' is distinct from me::text or
        member ->> 'device_id' is distinct from p_sender_device_id;
    if p_targets is distinct from required_targets
    then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;

    -- No partial returns or exception handlers: a later target's failure aborts every
    -- earlier claim and its bootstrap binding within the SAME PostgreSQL transaction.
    for target in select value from pg_catalog.jsonb_array_elements(p_targets) value loop
        select p.* into claimed from public.claim_mls_initial_key_package(
            p_sender_device_id, p_conversation_id, p_bootstrap_id,
            (target ->> 'user_id')::uuid, target ->> 'device_id',
            (target ->> 'revision')::bigint, target ->> 'signature_key') p;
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
    then raise exception 'mls_directory_changed' using errcode = 'ML007'; end if;
end;
$$;
revoke execute on function public.claim_mls_initial_key_packages(text,uuid,uuid,jsonb)
    from public, anon, authenticated;
grant execute on function public.claim_mls_initial_key_packages(text,uuid,uuid,jsonb)
    to authenticated;
