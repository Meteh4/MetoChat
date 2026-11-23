-- P04-058/059: signed per-device statements about locally accepted MLS state.
-- The Delivery Service treats the frame as opaque and only binds its claimed event tuple to an
-- accepted commit row. It does not authenticate the device signature; clients must verify against
-- a locally pinned active-device fingerprint before comparing echoes.

create table if not exists public.mls_group_state_echoes (
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    group_id text not null references public.mls_conversation_groups (group_id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    epoch bigint not null,
    commit_seq bigint not null,
    commit_hash text not null,
    serialized_echo text not null,
    updated_at timestamptz not null default now(),
    primary key (conversation_id, group_id, user_id, device_id),
    constraint mls_group_state_echo_epoch_positive check (epoch > 0),
    constraint mls_group_state_echo_seq_positive check (commit_seq > 0),
    constraint mls_group_state_echo_hash_shape check (commit_hash ~ '^[0-9a-f]{64}$'),
    constraint mls_group_state_echo_frame_bounded check (char_length(serialized_echo) between 1 and 8192),
    constraint mls_group_state_echo_device_uuid check (
        device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    foreign key (conversation_id, group_id, commit_seq)
        references public.mls_group_commit_events (conversation_id, group_id, commit_seq)
        on delete cascade
);

alter table public.mls_group_state_echoes enable row level security;
revoke all on public.mls_group_state_echoes from anon, authenticated;

create or replace function public.publish_mls_group_state_echo(
    p_conversation_id uuid,
    p_group_id text,
    p_device_id text,
    p_epoch bigint,
    p_commit_seq bigint,
    p_commit_hash text,
    p_serialized_echo text
)
returns boolean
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
    if p_group_id is null or p_group_id = '' or char_length(p_group_id) > 512
       or p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or p_epoch is null or p_epoch < 1 or p_commit_seq is null or p_commit_seq < 1
       or p_commit_hash is null or p_commit_hash !~ '^[0-9a-fA-F]{64}$'
       or p_serialized_echo is null or char_length(p_serialized_echo) not between 1 and 8192
       or p_serialized_echo !~ '^[A-Za-z0-9+/]+={0,2}$'
    then
        raise exception 'invalid_mls_group_state_echo' using errcode = 'EM016';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
         where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) or not exists (
        select 1
          from public.mls_devices d
         where d.user_id = me and d.device_id = p_device_id and d.lifecycle = 'active'
    ) then
        raise exception 'mls_group_state_echo_forbidden' using errcode = 'EE007';
    end if;
    if not exists (
        select 1
          from public.mls_group_commit_events e
         where e.conversation_id = p_conversation_id
           and e.group_id = p_group_id
           and e.epoch = p_epoch
           and e.commit_seq = p_commit_seq
           and e.commit_hash = lower(p_commit_hash)
    ) then
        raise exception 'mls_group_state_echo_event_mismatch' using errcode = 'EM018';
    end if;

    insert into public.mls_group_state_echoes (
        conversation_id, group_id, user_id, device_id, epoch, commit_seq, commit_hash, serialized_echo, updated_at
    ) values (
        p_conversation_id, p_group_id, me, p_device_id, p_epoch, p_commit_seq,
        lower(p_commit_hash), p_serialized_echo, now()
    )
    on conflict (conversation_id, group_id, user_id, device_id) do update
       set epoch = excluded.epoch,
           commit_seq = excluded.commit_seq,
           commit_hash = excluded.commit_hash,
           serialized_echo = excluded.serialized_echo,
           updated_at = excluded.updated_at
     where public.mls_group_state_echoes.commit_seq < excluded.commit_seq;
    return true;
end;
$$;

revoke all on function public.publish_mls_group_state_echo(uuid, text, text, bigint, bigint, text, text) from public, anon;
grant execute on function public.publish_mls_group_state_echo(uuid, text, text, bigint, bigint, text, text) to authenticated;

comment on table public.mls_group_state_echoes is
    'Opaque signed device assertions about an exact accepted MLS commit. The DS binds event metadata but does not verify signatures or claim fork-freedom.';
