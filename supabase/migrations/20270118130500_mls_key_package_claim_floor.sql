-- P03-023: bound KeyPackage claims so no member can drain a peer's stock.
--
-- The publish side has had a mailbox ceiling since P03-019 (`EE026`, 40 rows). Nothing bounded the other
-- direction. `claim_mls_key_package` required only that the caller be authenticated, share a conversation with
-- the target, and present the exact package text — and `get_mls_key_packages` hands any member the unclaimed
-- packages of the devices in that conversation. A member could therefore consume a peer's stock package by
-- package: every single claim legal, the total unbounded, and because a claim is irrevocable consumption
-- (ADR 0078 §1) the victim cannot undo it by re-publishing into a group it can no longer join.
--
-- The bound is a floor of 10 live packages per (owner, device, key_version) — ADR 0078 §1's low-stock
-- threshold, the same number the owner's own replenishment triggers on, over the same predicate the publish
-- ceiling uses. A refusal means "this device is already being asked to refill", never "your group is too big".
--
-- Two properties are kept deliberately. (1) The floor is one more condition inside the existing single
-- conditional UPDATE, so a claim remains atomic and single-writer: `set claimed_at = now()` still carries its
-- own `claimed_at is null` guard in the same statement, which is what the claim-semantics ratchet asserts.
-- (2) `accept_mls_group_commit` is NOT floored: that path is bounded by its 64-package batch limit and by the
-- 150-leaf ceiling it checks before claiming anything (P03-021b), and a floor there would let the size of a
-- victim's mailbox decide whether a legitimate Add of new members succeeds.
--
-- The body below is the definition from 20270118130000_mls_key_package_lifetime_expiry.sql plus exactly two
-- inserted blocks (the floor predicate, and the EE027 attribution after the update), verified mechanically:
-- deleting both reproduces that source byte for byte. Signatures and attributes are unchanged, so `create or
-- replace` keeps the existing `grant execute` and the function identity rather than creating an overload.

create or replace function public.claim_mls_key_package(
    p_device_id text,
    p_key_version integer,
    p_key_package text
)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    claimed text;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    update public.mls_key_packages p
       set claimed_at = now()
     where p.user_id <> me
       and p.device_id = p_device_id
       and p.key_version = p_key_version
       and p.key_package = p_key_package
       and p.claimed_at is null
       -- The same window as `get_mls_key_packages`, and for the sharper reason: a claim is single-use, so
       -- consuming an expired package both fails the Welcome and deletes the only row that could have been
       -- re-offered. Refusing it here keeps the package unclaimed and the error typed (`EE024`).
       and p.expires_at + interval '1 hour' > now()
       -- P03-023: a claim is bounded, not merely authenticated. The mailbox is readable by any member of a
       -- shared conversation, so possessing the package text is not a limit: without a floor one member could
       -- consume a peer's entire stock, one package at a time, and leave the peer unable to be added anywhere.
       -- 10 is ADR 0078 §1's low-stock threshold, so the refusal lands exactly where replenishment has already
       -- been asked for, and it counts the same rows as `publish_mls_key_package`'s ceiling (unclaimed, inside
       -- lifetime) so the two bounds agree by construction rather than by comment.
       and (
           select count(*) from public.mls_key_packages q
            where q.user_id = p.user_id
              and q.device_id = p.device_id
              and q.key_version = p.key_version
              and q.claimed_at is null
              and q.expires_at + interval '1 hour' > now()
       ) > 10
       and exists (
           select 1
           from public.conversation_participants mine
           join public.conversation_participants peer
             on peer.conversation_id = mine.conversation_id
            and peer.user_id = p.user_id
           where mine.user_id = me
       )
    returning p.key_package into claimed;
    if claimed is null then
        -- Attribution, not decoration: a missed `claimed_at is null` guard, a closed lifetime window and the new
        -- floor all leave this function with nothing to return, and a caller cannot tell them apart from outside.
        -- Only the floor means "ask again after the peer refills", so it gets its own code; the stock is re-read
        -- to decide which refusal to report, never inferred from the update that matched nothing.
        if (
            select count(*) from public.mls_key_packages q
             where q.user_id = (
                 select t.user_id from public.mls_key_packages t
                  where t.device_id = p_device_id and t.key_version = p_key_version
                    and t.key_package = p_key_package and t.user_id <> me
                  limit 1
             )
               and q.device_id = p_device_id
               and q.key_version = p_key_version
               and q.claimed_at is null
               and q.expires_at + interval '1 hour' > now()
        ) between 1 and 10 then
            raise exception 'key_package_claim_quota_exceeded' using errcode = 'EE027';
        end if;
        raise exception 'key_package_unavailable' using errcode = 'EE024';
    end if;
    return claimed;
end;
$$;
