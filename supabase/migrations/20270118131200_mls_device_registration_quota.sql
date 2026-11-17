-- P02-036: bound how many new device identities one account can open in a window.
--
-- WHAT WAS ALREADY BOUNDED, measured rather than assumed. `register_mls_device` cannot be called without a
-- challenge issued to this account and this device, and a challenge is one-shot and expiring (EE016 / EE017 /
-- EE018), so a *replay* of one registration is already impossible. `publish_mls_key_package` caps a mailbox at
-- 40 unclaimed rows (20270118130100), and `commit_mls_message` is capped per conversation per minute
-- (20270118130600). What nothing capped was the number of rows one account could put into `mls_devices`: every
-- accepted registration is a permanent directory row plus a `mls_device_key_history` append, and a valid
-- session — a leaked JWT, a compromised auth token, a client bug in the pairing loop — could therefore grow the
-- directory and the ledger without limit while every existing control stayed satisfied.
--
-- WHY THE COUNT IS READ FROM `mls_devices` INSTEAD OF A COUNTER TABLE. The acceptance is about registrations,
-- and a registration is a row: "excess registrations fail with a bounded generic error and do not create rows".
-- Counting rows makes the quota and the evidence the same fact, so they cannot drift, and it gives the retry
-- semantics for free — a refused attempt creates no row, spends nothing, and stays refused for the rest of the
-- window, which is what a *rate* limit on a permanent resource should look like. A separate attempts counter
-- would have to be pruned, and would punish exactly the client whose response was lost in transit.
--
-- WHY `key_version` BUMPS DO NOT COUNT. A rotated leaf is a new version of the same device, not a new device
-- (the DDL says so in `20270118123800`), and rotation is the recovery path: a device that lost its vault rotates
-- rather than re-pairing. Counting bumps here would spend the account budget on self-repair. Per-device key churn
-- is the separate control the roadmap calls P02-037, and it belongs in the same place for the same reason.
--
-- WHY 8 PER 24 HOURS, and what that number is not. It is a judgement, not a measurement, and it is recorded as
-- one: the realistic device set this product supports is a phone, a desktop, a tablet and a linked pairing, and
-- the last of those writes no `mls_devices` row of its own. Eight is roughly double that, so the control binds
-- flooding and cannot bind recovery or a family's device churn. A tighter number would be a stricter claim
-- about real usage than anything in this repository supports.
--
-- REVOKED ROWS COUNT, and that is the point. The ceiling bounds permanent growth, so retiring a device does not
-- free a slot early: the directory row and its ledger append are exactly what is being limited, and filtering on
-- `lifecycle = 'active'` would turn revocation into a way to make room for more rows. The slot opens when the row
-- ages out of the window, or when the row is actually gone.
--
-- WHAT THIS DOES NOT CLAIM. The check reads a count and inserts, without serialising the two, so `k` concurrent
-- registrations for `k` *different* devices can all pass and the window can end at ceiling + k - 1 rows. Making
-- it exact needs a per-account lock; the only per-account row both paths already touch is `profiles`, and taking
-- `for update` on it would put a deadlock edge between device registration and profile edits / account deletion
-- for a bound that is about storage growth, not correctness. The overshoot is therefore recorded instead of
-- papered over. And nothing here limits *attempts*: `request_mls_device_challenge` still mints rows in
-- `mls_device_challenges`, which are one-shot, expiring and not readable by clients.
--
-- PLACEMENT. The gate sits after the shape checks and before the challenge row is locked and claimed, so an
-- over-quota call answers without taking a row lock an in-flight registration may be holding. It is NOT there to
-- save the challenge: measured by moving the whole clause after the claim and re-running
-- tools/p02-036-tests/, the challenge still survived every refusal, because raising inside the function aborts
-- the statement and the UPDATE's own write goes with it. Placement is about cheap refusals and lock time; the
-- rollback is what protects the pairing, and it protects it in both orders.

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

    perform 'p02-036:begin'; -- P02-036: the delta marker; see tools/verify-registration-quota.py
    -- The ceiling binds NEW device identities, and only those. A device the account already has is rotating
    -- a key, not joining -- so the first conjunct skips it, and the second counts only first sightings
    -- (`not exists` an earlier row for the same device) so a rotation never spends the budget either. Without
    -- the first, an account at the ceiling could not recover a lost vault; without the second, a churn-heavy
    -- account could not add a device at all. A refused call inserts nothing, so a refusal moves neither count.
    if not exists (
        select 1 from public.mls_devices known
         where known.user_id = v_user
           and known.device_id = p_device_id
    ) and (
        select count(*)
          from public.mls_devices seen
         where seen.user_id = v_user
           and seen.created_at > now() - interval '24 hours'
           and not exists (
               select 1
                 from public.mls_devices earlier
                where earlier.user_id = seen.user_id
                  and earlier.device_id = seen.device_id
                  and earlier.created_at < seen.created_at
           )
    ) >= 8 then
        raise exception 'device_registration_quota_exceeded' using errcode = 'EE032';
    end if;
    perform 'p02-036:end';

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

comment on function public.register_mls_device(text, integer, text, text, text, text, text, text) is
    'P02-011/P02-012/P02-013 plus P02-036: registers one MLS device identity for the calling account after a '
    'one-shot challenge and a presented proof. The signature is not verified here — pgcrypto has no Ed25519 '
    'verifier and ADR 0077 puts the Authentication Service in the client. At most 8 NEW device identities per '
    'account per 24 hours, counted from mls_devices rows so a refusal costs nothing; over that, EE032 and no row.';
