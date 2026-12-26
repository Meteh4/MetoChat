-- P03-035: expose the authenticated conversation device directory for committed-leaf checks.
--
-- The client still treats the native OpenMLS tree as the protocol authority. This RPC only returns
-- the public directory projection needed to refuse a send when a committed leaf is pending,
-- revoked, replaced, legacy-only, or carrying an identity that needs review.

create or replace function public.get_mls_conversation_devices(p_conversation_id uuid)
returns table (
    user_id uuid,
    device_id text,
    key_version integer,
    ciphersuite text,
    signing_key_fingerprint text,
    lifecycle text
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
          join public.conversations c on c.id = cp.conversation_id
         where cp.conversation_id = p_conversation_id
           and cp.user_id = me
           and c.kind = 'group'
           and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    return query
    select d.user_id,
           d.device_id,
           d.key_version,
           d.ciphersuite,
           d.signing_key_fingerprint,
           d.lifecycle
      from public.conversation_participants cp
      join public.mls_devices d on d.user_id = cp.user_id
     where cp.conversation_id = p_conversation_id
     order by d.user_id, d.device_id, d.key_version desc;
end;
$$;

comment on function public.get_mls_conversation_devices(uuid) is
    'Returns public MLS device identities and lifecycle states for an authenticated participant; private keys and group state never cross the RPC boundary.';
revoke all on function public.get_mls_conversation_devices(uuid) from public, anon;
grant execute on function public.get_mls_conversation_devices(uuid) to authenticated;

notify pgrst, 'reload schema';
