-- P04-058/059 continuation: participants may fetch opaque echo rows for an opaque group.
-- This does not authenticate frames, establish completeness, or assert agreement. Clients must
-- intersect rows with the current device directory and their own approved key-history pins.

create or replace function public.get_mls_group_state_echoes(
    p_conversation_id uuid,
    p_group_id text
)
returns table (
    user_id uuid,
    device_id text,
    key_version integer,
    signing_key_fingerprint text,
    epoch bigint,
    commit_seq bigint,
    commit_hash text,
    serialized_echo text,
    updated_at timestamptz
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
    if p_conversation_id is null or p_group_id is null or p_group_id = '' or char_length(p_group_id) > 512 then
        raise exception 'invalid_mls_group_state_echo_query' using errcode = 'EM016';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
         where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) or not exists (
        select 1
          from public.mls_conversation_groups g
         where g.conversation_id = p_conversation_id and g.group_id = p_group_id
    ) then
        raise exception 'mls_group_state_echo_forbidden' using errcode = 'EE007';
    end if;

    return query
    select e.user_id, e.device_id, d.key_version, d.signing_key_fingerprint,
           e.epoch, e.commit_seq, e.commit_hash, e.serialized_echo, e.updated_at
      from public.mls_group_state_echoes e
      join public.mls_devices d
        on d.user_id = e.user_id and d.device_id = e.device_id and d.lifecycle = 'active'
     where e.conversation_id = p_conversation_id and e.group_id = p_group_id
     order by e.user_id, e.device_id
     limit 257;
end;
$$;

revoke all on function public.get_mls_group_state_echoes(uuid, text) from public, anon;
grant execute on function public.get_mls_group_state_echoes(uuid, text) to authenticated;

comment on function public.get_mls_group_state_echoes(uuid, text) is
    'Returns active devices'' opaque echo frames and current directory fingerprints to a conversation participant. The caller must enforce its own approved pins and must not infer completeness or consistency from this response.';
