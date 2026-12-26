-- P03-019: low-stock KeyPackage replenishment needs a mailbox ceiling the server enforces.
--
-- The client side of this box (MlsDeviceLifecycleCoordinator) counts its own unclaimed packages from
-- the mailbox read it already performs and tops up toward ADR 0078 §1's target of 25. Nothing in the
-- schema bounded how large a device's mailbox could grow: publish_mls_key_package accepted one row per
-- call forever, so a buggy or replaying client could write without limit. 40 is deliberately above the
-- target so a healthy top-up never trips it, and it counts only rows that are unclaimed and still inside
-- their lifetime (20270118130000_mls_key_package_lifetime_expiry), so an offline device's stale stock
-- cannot lock it out of publishing.
--
-- The body below is reproduced from 20261114143539_mls_key_package_mailbox.sql and gains only the guard;
-- the ciphersuite/identity checks, the device-registration gate, and the
-- on conflict (user_id, device_id, key_version, key_package) do update dedupe are unchanged, so
-- publication stays exactly as idempotent as it was and no earlier hardening is reverted.

create or replace function public.publish_mls_key_package(
    p_device_id text,
    p_key_version integer,
    p_ciphersuite text,
    p_key_package text
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    row_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or p_key_version is null or p_key_version < 1
       or p_ciphersuite is distinct from 'MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519'
       or p_key_package is null or p_key_package = ''
       or char_length(p_key_package) > 400000
    then
        raise exception 'invalid_mls_key_package' using errcode = 'EE023';
    end if;
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_device_id
          and d.key_version = p_key_version
          and d.lifecycle in ('pending_approval', 'active')
    ) then
        raise exception 'device_not_registered' using errcode = 'EE022';
    end if;

    -- P03-019: the mailbox ceiling is owned by the server, not by the caller. A device topping
    -- itself up (ADR 0078 §1 target of 25) must never be able to grow its mailbox without bound,
    -- and a client bug or a replayed loop must not turn into storage exhaustion. Expired rows are
    -- excluded so a long-offline device is not locked out by stock it can no longer use, and the
    -- package being published is excluded so that re-publishing the same package stays idempotent
    -- even at a full mailbox: a lost response must always be retryable.
    if (
        select count(*) from public.mls_key_packages p
         where p.user_id = me
           and p.device_id = p_device_id
           and p.key_version = p_key_version
           and p.claimed_at is null
           and p.expires_at + interval '1 hour' > now()
           and p.key_package is distinct from p_key_package
    ) >= 40 then
        raise exception 'key_package_quota_exceeded' using errcode = 'EE026';
    end if;

    insert into public.mls_key_packages (user_id, device_id, key_version, ciphersuite, key_package)
    values (me, p_device_id, p_key_version, p_ciphersuite, p_key_package)
    on conflict (user_id, device_id, key_version, key_package)
    do update set key_package = excluded.key_package
    returning id into row_id;
    return row_id;
end;
$$;

comment on function public.publish_mls_key_package(text, integer, text, text) is
    'Publishes one public, single-use MLS KeyPackage for this registered device, bounded by a 40-package live mailbox ceiling. It never accepts private provider material.';

notify pgrst, 'reload schema';
