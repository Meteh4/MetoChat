-- P02-037: bound how fast one device can keep replacing its own public key.
--
-- WHAT WAS MEASURED BEFORE WRITING THIS. Three things already limit the path, and none of them limits its *rate*.
-- (1) `mls_devices_identity_unique` is `(user_id, device_id, key_version)`, so re-registering the version a
-- device already has is a conflict (EE021), not a new row. (2) `mls_devices_one_open_row_per_key` is a partial
-- unique index on `signing_key_fingerprint` for `pending_approval`/`active` rows, so churn cannot be manufactured
-- with the same key material -- every accepted row needs a genuinely new signing key. (3) History cannot be
-- rewritten at all: `mls_device_key_history` has its append-only guard (two triggers on the live table, verified
-- 2026-11-16), and `mls_devices` has exactly one UPDATE in the entire migration history -- `revoke_mls_device`
-- setting `lifecycle = 'revoked'` -- so nothing a client sends can revise a row that is already recorded. What
-- was unbounded is the *count*: each accepted new `key_version` is another permanent directory row and another
-- immutable ledger append, on a path P02-036 exempts by design. The shipped client never rotates at all
-- (`MlsDeviceLifecycleCoordinator` registers `own?.version ?: 1`, the version it already reads back), so the
-- only reachable traffic today is a crafted one under a leaked session.
--
-- WHY A SEPARATE GATE, AND NOT A RAISED P02-036 CEILING. P02-036 counts new device identities and deliberately
-- does not count rotations, because counting them there would bill recovery to the device budget. The bound on
-- key updates therefore belongs on the *other* branch of the same test: if the device is known, this gate
-- applies; if it is new, P02-036's does. Read together, the two are one rule: a fixed number of permanent rows
-- per account per window, whichever path produced them.
--
-- WHY NOT ALSO REQUIRE `p_key_version` TO INCREASE. It looks like the stronger control and it is tempting for
-- symmetry, but the failure it would prevent is already inert: the read path takes the highest version (the
-- client selects `maxByOrNull { it.version }` for its own device and the directory read ranks peers the same
-- way), and a lower row cannot take an active device's place while another is active because of the
-- one-active-per-device index. A strict increase rule would instead put a new refusal on the recovery path, for
-- a device whose local state is behind the server's. So monotonicity is recorded here as not needed, not added
-- for tidiness.
--
-- WHY A DUPLICATE IDENTITY IS NOT CHARGED. `not exists` on the exact (device, key_version) pair means the gate
-- only refuses calls that would have created a row. Without it, a device at its ceiling that re-sends a version it
-- already has would read `EE033` (wait) instead of `EE021` (you already have that), which is the kind of refusal
-- that gets "fixed" by retrying for a day. tools/p02-037-tests/ pins this: the duplicate still answers EE021 at a
-- full window.
--
-- WHY 4 PER 24 HOURS, and what that number is not. A judgement, not a measurement, and it is written as one: no
-- legitimate client path rotates today, so the number is only ever consumed by recovery plus retries, and four
-- per day is well above that while still capping a flood that would otherwise append forever. A tighter number
-- would be a claim about future auto-rotation intervals that this repository has not decided yet.
--
-- WHAT THIS DOES NOT CLAIM. It is not serialised either: k concurrent updates can land on ceiling + k - 1, and
-- the same reasoning as P02-036 applies (the only per-account row both paths touch is `profiles`). It does not
-- limit `request_mls_device_challenge`, which mints one-shot rows that expire and are not client-readable. And
-- it does not mean a rotation is trusted: the server still verifies nothing about the signature (ADR 0077 puts
-- the Authentication Service in the client), it only bounds how often a device may claim a new key.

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

    perform 'p02-037:begin'; -- P02-037: the delta marker; see tools/verify-key-update-quota.py
    -- P02-037: the other side of the branch the ceiling above deliberately leaves open. A device this account
    -- already has is exempt from the device count -- that exemption is what keeps vault recovery free -- so key
    -- updates need their own bound here: at most 4 NEW key versions per device per rolling 24 hours. Only rows
    -- that follow an earlier row for the same device are counted (`exists prior`), so the registration that
    -- opened the device is not charged to its update budget; the two ceilings together bound permanent growth to
    -- 8 devices x (1 + 4) = 40 directory rows and 40 ledger appends per account per window, which is arithmetic
    -- on the two numbers below, not a measurement of traffic. A refused call inserts nothing, so it spends
    -- nothing. Same non-serialisation as above, same reason.
    if exists (
        select 1 from public.mls_devices known
         where known.user_id = v_user
           and known.device_id = p_device_id
    ) and not exists (
        -- A call that cannot create a row must not be charged for one. `mls_devices_identity_unique` would refuse
        -- this (device, key_version) pair at the insert anyway, so letting the quota answer first would replace a
        -- true message -- you already registered that -- with a false one -- wait until tomorrow. Same reason
        -- P02-036 counts first sightings: a conflict spends nothing, so it must not look like a quota.
        select 1 from public.mls_devices same
         where same.user_id = v_user
           and same.device_id = p_device_id
           and same.key_version = p_key_version
    ) and (
        select count(*)
          from public.mls_devices churn
         where churn.user_id = v_user
           and churn.device_id = p_device_id
           and churn.created_at > now() - interval '24 hours'
           and exists (
               select 1
                 from public.mls_devices prior
                where prior.user_id = churn.user_id
                  and prior.device_id = churn.device_id
                  and prior.created_at < churn.created_at
           )
    ) >= 4 then
        raise exception 'key_update_quota_exceeded' using errcode = 'EE033';
    end if;
    perform 'p02-037:end';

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
    'P02-011/P02-012/P02-013 plus P02-036 and P02-037: registers one MLS device identity for the calling account '
    'after a one-shot challenge and a presented proof. The signature is not verified here — pgcrypto has no '
    'Ed25519 verifier and ADR 0077 puts the Authentication Service in the client. At most 8 NEW device identities '
    'and 4 key updates per existing device per account per 24 hours, both counted from mls_devices rows so a '
    'refusal costs nothing; over those, EE032 and EE033 with no row.';
