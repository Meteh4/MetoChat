-- =============================================================================================
-- P02-011 / P02-012 / P02-013 — registration through a validated RPC, no direct writes, and an
-- active-only read
-- =============================================================================================
--
-- The shape of the rule, in one sentence: a client may **ask** for a challenge and **submit** a
-- registration with a proof, and may read the directory; it may not write the directory.
--
-- What the server can and cannot check
-- ------------------------------------
-- The server enforces *who is asking* (`auth.uid()`), that the challenge was issued to that
-- account and that device, that it is unexpired and unused, and that a proof signature was
-- presented at all. It **cannot** verify the signature: verifying an MLS leaf signature needs the
-- curve the clients hold, and pgcrypto has no Ed25519 verifier. That is not an oversight — ADR 0077
-- puts the Authentication Service in the **client**, so the DS stores a signed binding and the
-- clients validate it. This migration therefore says exactly what it checked and nothing more; a
-- proof is refused when absent or malformed, never claimed as verified.
--
-- Typed error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EE401 not_authenticated   EE015 invalid_device_id
--   EE016 challenge_unknown         EE017 challenge_consumed
--   EE018 challenge_expired         EE019 proof_missing
--   EE020 ciphersuite_unsupported   EE021 device_identity_conflict
--   EE022 device_not_found

-- ---------------------------------------------------------------------------------------------
-- 1. One-shot challenges (P02-011)
-- ---------------------------------------------------------------------------------------------

create table public.mls_device_challenges (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    -- 64 hex characters: two v4 UUIDs' worth of platform randomness, so no pgcrypto dependency.
    challenge text not null,
    created_at timestamptz not null default now(),
    expires_at timestamptz not null default now() + interval '10 minutes',
    consumed_at timestamptz,

    constraint mls_device_challenges_device_id_is_v4 check (
        device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    constraint mls_device_challenges_challenge_shape check (challenge ~ '^[0-9a-f]{64}$'),
    constraint mls_device_challenges_one_per_device unique (user_id, device_id, challenge)
);

comment on table public.mls_device_challenges is
    'Single-use registration challenges (P02-011). No client may read or write this table: both directions go through the functions below.';

alter table public.mls_device_challenges enable row level security;

-- Deliberately no policy: with RLS on and nothing granted, every client access fails. The
-- functions are SECURITY DEFINER and run as the owner, which is the only path that needs the rows.
revoke all on public.mls_device_challenges from anon, authenticated;

-- ---------------------------------------------------------------------------------------------
-- 2. Ask for a challenge (P02-011)
-- ---------------------------------------------------------------------------------------------

create function public.request_mls_device_challenge(p_device_id text)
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
        raise exception 'EE401 not_authenticated';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' then
        raise exception 'EE015 invalid_device_id';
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

comment on function public.request_mls_device_challenge(text) is
    'Issues a single-use registration challenge to the signed-in account for one device (P02-011).';

revoke all on function public.request_mls_device_challenge(text) from public, anon;
grant execute on function public.request_mls_device_challenge(text) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. Register with a proof (P02-011)
-- ---------------------------------------------------------------------------------------------

create function public.register_mls_device(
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
        raise exception 'EE401 not_authenticated';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' then
        raise exception 'EE015 invalid_device_id';
    end if;
    if p_ciphersuite is distinct from 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519' then
        raise exception 'EE020 ciphersuite_unsupported';
    end if;
    -- Presence is all the server can check (see the header). An absent proof is a refusal.
    if p_proof_signature is null or length(p_proof_signature) = 0 then
        raise exception 'EE019 proof_missing';
    end if;

    select id, expires_at into v_challenge_id, v_expires
      from public.mls_device_challenges
     where user_id = v_user
       and device_id = p_device_id
       and challenge = p_challenge
     for update;

    if v_challenge_id is null then
        raise exception 'EE016 challenge_unknown';
    end if;
    if v_expires < now() then
        raise exception 'EE018 challenge_expired';
    end if;

    -- Claim it atomically: the UPDATE's predicate is the guard, so two concurrent registrations
    -- carrying one challenge cannot both succeed.
    update public.mls_device_challenges
       set consumed_at = now()
     where id = v_challenge_id
       and consumed_at is null
    returning id into v_claimed;

    if v_claimed is null then
        raise exception 'EE017 challenge_consumed';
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
        raise exception 'EE021 device_identity_conflict';
    end;

    return v_id;
end;
$$;

comment on function public.register_mls_device(text, integer, text, text, text, text, text, text) is
    'Registers this account''s device as pending_approval, consuming a single-use challenge (P02-011). The proof signature is required but validated by clients (ADR 0077): the DS has no Ed25519 verifier and does not pretend to.';

revoke all on function public.register_mls_device(text, integer, text, text, text, text, text, text) from public, anon;
grant execute on function public.register_mls_device(text, integer, text, text, text, text, text, text) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 4. Revocation is a validated RPC too (P02-012)
-- ---------------------------------------------------------------------------------------------

create function public.revoke_mls_device(p_device_id text, p_key_version integer)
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
        raise exception 'EE401 not_authenticated';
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
        raise exception 'EE022 device_not_found';
    end if;
end;
$$;

comment on function public.revoke_mls_device(text, integer) is
    'Retires one of the caller''s own device rows (P02-012). Activation is a separate owner decision (P02-008, P08 pairing) and is deliberately not available here.';

revoke all on function public.revoke_mls_device(text, integer) from public, anon;
grant execute on function public.revoke_mls_device(text, integer) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 5. The active-only read (P02-013)
-- ---------------------------------------------------------------------------------------------

create view public.mls_active_devices with (security_invoker = true) as
select
    d.user_id,
    d.device_id,
    d.key_version,
    d.ciphersuite,
    d.signing_key_fingerprint,
    d.leaf_public_key,
    d.binding_signature,
    d.activated_at
from public.mls_devices d
where d.lifecycle = 'active';

comment on view public.mls_active_devices is
    'Sender fan-out reads here (P02-013): pending, revoked, replaced and legacy-only rows are absent by construction. security_invoker keeps the base table''s RLS in force, so this view cannot widen what a caller may see.';

grant select on public.mls_active_devices to authenticated;
revoke all on public.mls_active_devices from anon;

-- ---------------------------------------------------------------------------------------------
-- 6. Self-assertion: the door is the RPC, and nothing else (P02-012)
-- ---------------------------------------------------------------------------------------------

do $$
declare
    v_write_policies integer;
    v_challenge_policies integer;
    v_invoker boolean;
begin
    if has_table_privilege('authenticated', 'public.mls_devices', 'INSERT')
       or has_table_privilege('authenticated', 'public.mls_devices', 'UPDATE')
       or has_table_privilege('authenticated', 'public.mls_devices', 'DELETE') then
        raise exception 'P02-012 violated: authenticated still holds write privileges on public.mls_devices';
    end if;

    select count(*) into v_write_policies
      from pg_policies
     where schemaname = 'public'
       and tablename = 'mls_devices'
       and cmd in ('INSERT', 'UPDATE', 'DELETE', 'ALL');
    if v_write_policies <> 0 then
        raise exception 'P02-012 violated: % write policies exist on public.mls_devices', v_write_policies;
    end if;

    select count(*) into v_challenge_policies
      from pg_policies
     where schemaname = 'public'
       and tablename = 'mls_device_challenges';
    if v_challenge_policies <> 0 then
        raise exception 'P02-011 violated: the challenge table must have no client policy';
    end if;

    select coalesce(bool_or(reloptions::text like '%security_invoker=true%'), false)
      into v_invoker
      from pg_class
     where oid = 'public.mls_active_devices'::regclass;
    if not v_invoker then
        raise exception 'P02-013 violated: public.mls_active_devices must be security_invoker';
    end if;

    if not has_function_privilege('authenticated', 'public.register_mls_device(text, integer, text, text, text, text, text, text)', 'EXECUTE')
       or not has_function_privilege('authenticated', 'public.request_mls_device_challenge(text)', 'EXECUTE') then
        raise exception 'P02-011 violated: the registration RPCs are not executable by authenticated';
    end if;
    if has_function_privilege('anon', 'public.register_mls_device(text, integer, text, text, text, text, text, text)', 'EXECUTE') then
        raise exception 'P02-011 violated: anon may call register_mls_device';
    end if;
end
$$;
