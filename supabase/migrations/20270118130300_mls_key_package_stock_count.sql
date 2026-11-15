-- P03-020: the client cannot act on ADR 0078 §1's refill threshold without a count it can own.
--
-- `get_mls_key_packages` is conversation-scoped: it answers "what may I offer to the members of this
-- conversation", joining conversation_participants to decide that. That is the right shape for the send
-- path, where a conversation exists, and the wrong shape for the foreground trigger the ADR names
-- ("App foreground, and after a Welcome is processed, whenever stock is below target") — a foreground
-- sweep has no conversation, and a device that is not in *this* conversation's mailbox view would be
-- measured as empty. Reusing the conversation read for stock would also pull up to 400 KB of base64 per
-- row to count rows, on every app resume.
--
-- So this adds the missing device-scoped read. It is deliberately the SAME predicates the mailbox uses,
-- not a looser count: unclaimed, inside the lifetime plus OpenMLS's one-hour skew, and on a device whose
-- lifecycle is `active`. Any other combination would let the client believe it is stocked with packages
-- the claim RPC would refuse, which is the failure mode this whole chain (20270118130000 /
-- 20270118130100 / 20270118130200) exists to close.
--
-- Public fields only: a count, no key package bytes, no fingerprint, nothing that identifies a peer.
-- Key versions are counted together because ADR 0078 §1 sets its stock target per *device*, and a device
-- rotating to key_version 2 legitimately holds stock from both while the old one is still offerable.

create or replace function public.get_mls_key_package_stock(p_device_id text)
returns integer
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    v_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    then
        raise exception 'invalid_mls_device_id' using errcode = 'EE023';
    end if;
    select count(*) into v_count
    from public.mls_key_packages p
    join public.mls_devices d
      on d.user_id = p.user_id
     and d.device_id = p.device_id
     and d.key_version = p.key_version
    where p.user_id = me
      and p.device_id = p_device_id
      and p.claimed_at is null
      and p.expires_at + interval '1 hour' > now()
      and d.lifecycle = 'active';
    return v_count;
end;
$$;

comment on function public.get_mls_key_package_stock(text) is
    'How many KeyPackages this caller''s own device currently has that the mailbox would actually offer: '
    'unclaimed, inside its lifetime plus the one-hour skew margin, on an active device row. A count only; '
    'it never returns package bytes and cannot read another account''s stock (user_id is pinned to auth.uid()).';
revoke all on function public.get_mls_key_package_stock(text) from public, anon;
grant execute on function public.get_mls_key_package_stock(text) to authenticated;

notify pgrst, 'reload schema';
