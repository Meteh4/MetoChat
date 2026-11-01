-- Authenticated, per-installation one-time KeyPackage replenishment (ADR 0058, T05).
-- A directory snapshot cannot tell a device how many of its packages have already been
-- claimed or expired. Return only this CURRENT session's own unclaimed/unexpired count; never
-- expose another device's inventory or accept a revoked MLS/device session.
create function public.get_mls_available_key_package_count(p_device_id text)
returns integer
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    available_count integer;
begin
    if p_device_id is null or p_device_id !~ '^[A-Za-z0-9_-]{8,128}$' then
        raise exception 'invalid_mls_device' using errcode = 'ML001';
    end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, s;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    select count(*)::integer into available_count
    from public.mls_key_packages kp
    where kp.user_id = me and kp.device_id = p_device_id
      and kp.claimed_at is null and kp.expires_at > now();
    return available_count;
end;
$$;

-- After a lost publish response a recipient may already have CLAIMED the package. Repeating
-- publish_mls_key_packages then correctly raises ML005, so exact-match confirmation must be
-- possible even for already claimed or expired references. Return only refs matching this
-- session's own device AND immutable wire/expiry, not a claim that a package is still available.
create function public.confirm_mls_key_package_publications(p_device_id text, p_packages jsonb)
returns text[]
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    item jsonb;
    reference text;
    expiry timestamptz;
    saved public.mls_key_packages%rowtype;
    confirmed text[] := array[]::text[];
    seen text[] := array[]::text[];
begin
    if p_device_id is null or p_device_id !~ '^[A-Za-z0-9_-]{8,128}$' then
        raise exception 'invalid_mls_device' using errcode = 'ML001';
    end if;
    if pg_catalog.jsonb_typeof(p_packages) is distinct from 'array'
        or pg_catalog.jsonb_array_length(p_packages) not between 1 and 25
    then
        raise exception 'invalid_mls_packages' using errcode = 'ML004';
    end if;
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions s on s.id = ds.auth_session_id and s.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, s;
    if not found then
        raise exception 'mls_device_session_required' using errcode = 'ML002';
    end if;
    for item in select value from pg_catalog.jsonb_array_elements(p_packages) loop
        if pg_catalog.jsonb_typeof(item) is distinct from 'object'
            or pg_catalog.jsonb_typeof(item -> 'package_ref') is distinct from 'string'
            or pg_catalog.jsonb_typeof(item -> 'key_package') is distinct from 'string'
            or pg_catalog.jsonb_typeof(item -> 'expires_at') is distinct from 'string'
        then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        reference := item ->> 'package_ref';
        if reference = any(seen) then
            raise exception 'invalid_mls_packages' using errcode = 'ML004';
        end if;
        seen := pg_catalog.array_append(seen, reference);
        expiry := (item ->> 'expires_at')::timestamptz;
        select * into saved from public.mls_key_packages kp
        where kp.user_id = me and kp.device_id = p_device_id and kp.package_ref = reference;
        if found then
            if saved.key_package is distinct from (item ->> 'key_package')
                or saved.expires_at is distinct from expiry
            then
                raise exception 'mls_package_reused' using errcode = 'ML005';
            end if;
            confirmed := pg_catalog.array_append(confirmed, reference);
        end if;
    end loop;
    return confirmed;
end;
$$;

revoke execute on function public.get_mls_available_key_package_count(text)
    from public, anon, authenticated;
revoke execute on function public.confirm_mls_key_package_publications(text, jsonb)
    from public, anon, authenticated;
grant execute on function public.get_mls_available_key_package_count(text) to authenticated;
grant execute on function public.confirm_mls_key_package_publications(text, jsonb) to authenticated;
comment on function public.get_mls_available_key_package_count(text) is
    'Counts only live, unclaimed KeyPackages owned by the current authenticated installation; client must still verify native state.';
comment on function public.confirm_mls_key_package_publications(text, jsonb) is
    'Confirms exact public wire/expiry for current-installation packages even after claim or expiry; never asserts availability or identity trust.';

notify pgrst, 'reload schema';
