-- P03-093: raise every MLS device-registration refusal with a machine-readable SQLSTATE.
--
-- WHY. Four definitions put the code inside the message text instead of an ERRCODE clause
-- (`raise exception 'EE020 ciphersuite_unsupported';`), so PostgREST reports the default `P0001` and a client
-- cannot tell an unsupported ciphersuite from a consumed challenge without matching prose. P03-011 needs that
-- distinction (retryable uncertainty vs permanent credential rejection) and P03-034 keeps server text out of
-- logs, so matching prose is not an option: the code has to arrive as a code.
--
-- HOW. Each definition below is the previous one verbatim except that every bare `raise exception 'EExxx …';`
-- gained `using errcode = 'EExxx'` carrying the same code the message already named. and the DDL is `create or replace`, because
-- these four names already exist in `20270118123900`/`20270118124000` — a bare `create function` there would
-- fail with 42723 rather than change anything. No message text changed, no signature changed, no logic moved,
-- so the existing GRANTs and the key-history trigger stay attached to the same function identity. The delta was
-- verified mechanically: deleting the inserted clauses reproduces the prior text byte for byte, at all 13 sites.

create or replace function public.request_mls_device_challenge(p_device_id text)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user uuid := auth.uid();
    v_challenge text;
begin
    if v_user is null then
        raise exception 'EE401 not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' then
        raise exception 'EE015 invalid_device_id' using errcode = 'EE015';
    end if;

    -- Housekeeping first: a consumed or expired challenge for this device is not a record worth
    -- keeping, and leaving them would let the table grow with every registration attempt.
    delete from public.mls_device_challenges
     where user_id = v_user
       and device_id = p_device_id
       and (consumed_at is not null or expires_at < now());

    v_challenge := replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', '');

    insert into public.mls_device_challenges (user_id, device_id, challenge)
    values (v_user, p_device_id, v_challenge);

    return v_challenge;
end;
$$;

create or replace function public.register_mls_device(
    p_device_id text,
    p_key_version integer,
    p_ciphersuite text,
    p_signing_key_fingerprint text,
    p_leaf_public_key text,
    p_binding_signature text,
    p_proof_signature text,
    p_challenge text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user uuid := auth.uid();
    v_challenge_id uuid;
    v_claimed uuid;
    v_expires timestamptz;
    v_id uuid;
begin
    -- The account is never an argument: a caller cannot register a device under another account
    -- because there is nothing to pass. This is P02-011's acceptance in one line.
    if v_user is null then
        raise exception 'EE401 not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' then
        raise exception 'EE015 invalid_device_id' using errcode = 'EE015';
    end if;
    if p_ciphersuite is distinct from 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519' then
        raise exception 'EE020 ciphersuite_unsupported' using errcode = 'EE020';
    end if;
    -- Presence is all the server can check (see the header). An absent proof is a refusal.
    if p_proof_signature is null or length(p_proof_signature) = 0 then
        raise exception 'EE019 proof_missing' using errcode = 'EE019';
    end if;

    select id, expires_at into v_challenge_id, v_expires
      from public.mls_device_challenges
     where user_id = v_user
       and device_id = p_device_id
       and challenge = p_challenge
     for update;

    if v_challenge_id is null then
        raise exception 'EE016 challenge_unknown' using errcode = 'EE016';
    end if;
    if v_expires < now() then
        raise exception 'EE018 challenge_expired' using errcode = 'EE018';
    end if;

    -- Claim it atomically: the UPDATE's predicate is the guard, so two concurrent registrations
    -- carrying one challenge cannot both succeed.
    update public.mls_device_challenges
       set consumed_at = now()
     where id = v_challenge_id
       and consumed_at is null
    returning id into v_claimed;

    if v_claimed is null then
        raise exception 'EE017 challenge_consumed' using errcode = 'EE017';
    end if;

    begin
        insert into public.mls_devices (
            user_id, device_id, key_version, ciphersuite,
            signing_key_fingerprint, leaf_public_key, binding_signature, lifecycle
        ) values (
            v_user, p_device_id, p_key_version, p_ciphersuite,
            p_signing_key_fingerprint, p_leaf_public_key, p_binding_signature, 'pending_approval'
        )
        returning id into v_id;
    exception when unique_violation then
        -- A duplicate identity is a conflict to report, not an upsert: two rows for one
        -- account/device/version would be two devices claiming one identity (P02-010).
        raise exception 'EE021 device_identity_conflict' using errcode = 'EE021';
    end;

    return v_id;
end;
$$;

create or replace function public.revoke_mls_device(p_device_id text, p_key_version integer)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_user uuid := auth.uid();
    v_updated integer;
begin
    if v_user is null then
        raise exception 'EE401 not_authenticated' using errcode = 'EE401';
    end if;

    update public.mls_devices
       set lifecycle = 'revoked',
           retired_at = now()
     where user_id = v_user
       and device_id = p_device_id
       and key_version = p_key_version
       and lifecycle in ('pending_approval', 'active');

    get diagnostics v_updated = row_count;
    if v_updated = 0 then
        raise exception 'EE022 device_not_found' using errcode = 'EE022';
    end if;
end;
$$;

create or replace function public.mls_device_key_history_is_append_only()
returns trigger
language plpgsql
as $$
begin
    -- An update would let the operator rewrite what a device published, which is the one thing
    -- this table exists to prevent. Deletion is left to the owner role because erasure (account
    -- deletion, P06-038) is the only legitimate removal, and no client can reach it: the DML
    -- grants below are revoked and RLS has no delete policy.
    raise exception 'EE023 key_history_append_only' using errcode = 'EE023';
end;
$$;
