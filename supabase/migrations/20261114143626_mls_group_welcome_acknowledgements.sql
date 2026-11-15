-- MLS Welcome acknowledgement boundary.
--
-- A DS acceptance is not a recipient join. The recipient acknowledges only after native OpenMLS
-- has authenticated the Welcome, checked the accepted commit hash/epoch, and durably joined the
-- group. The acknowledgement is an idempotent, device-scoped receipt; it never carries private
-- provider state or plaintext.

create table if not exists public.mls_group_commit_acknowledgements (
    receipt_id uuid not null references public.mls_group_commit_events (id) on delete cascade,
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    group_id text not null,
    epoch bigint not null,
    commit_hash text not null,
    acknowledged_at timestamptz not null default now(),

    primary key (receipt_id, user_id, device_id),
    constraint mls_group_commit_ack_device_id_is_v4 check (
        device_id ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    ),
    constraint mls_group_commit_ack_epoch_nonnegative check (epoch >= 1),
    constraint mls_group_commit_ack_hash_shape check (commit_hash ~ '^[0-9a-f]{64}$'),
    constraint mls_group_commit_ack_group_nonempty check (group_id <> '')
);

create index if not exists mls_group_commit_ack_user_device_epoch_idx
    on public.mls_group_commit_acknowledgements (user_id, device_id, acknowledged_at);

alter table public.mls_group_commit_acknowledgements enable row level security;
revoke all on public.mls_group_commit_acknowledgements from anon, authenticated;

create or replace function public.acknowledge_mls_group_commit(
    p_receipt_id uuid,
    p_group_id text,
    p_epoch bigint,
    p_commit_hash text,
    p_device_id text
)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    event_group text;
    event_epoch bigint;
    event_hash text;
    event_conversation uuid;
    event_recipient_devices text[];
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_receipt_id is null
       or p_group_id is null or p_group_id = '' or char_length(p_group_id) > 512
       or p_epoch is null or p_epoch < 1
       or p_commit_hash is null or p_commit_hash !~ '^[0-9a-fA-F]{64}$'
       or p_device_id is null
       or p_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
    then
        raise exception 'invalid_mls_ack' using errcode = 'EM021';
    end if;
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me
          and d.device_id = p_device_id
          and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active' using errcode = 'EE025';
    end if;

    select e.group_id, e.epoch, e.commit_hash, e.conversation_id, e.recipient_device_ids
      into event_group, event_epoch, event_hash, event_conversation, event_recipient_devices
      from public.mls_group_commit_events e
     where e.id = p_receipt_id
     for update;
    if event_group is null then
        raise exception 'mls_receipt_not_found' using errcode = 'EM022';
    end if;
    if event_group <> p_group_id
       or event_epoch <> p_epoch
       or event_hash <> lower(p_commit_hash)
    then
        raise exception 'mls_ack_mismatch' using errcode = 'EM023';
    end if;
    -- Empty recipient projections are legacy rows and remain recoverable. New accepted commits
    -- must not let an unrelated participant manufacture a successful join acknowledgement.
    if coalesce(array_length(event_recipient_devices, 1), 0) > 0
       and not (p_device_id = any(event_recipient_devices))
    then
        raise exception 'mls_ack_not_recipient' using errcode = 'EM026';
    end if;
    if not exists (
        select 1
          from public.conversation_participants cp
          join public.conversations c on c.id = cp.conversation_id
         where cp.conversation_id = event_conversation
           and cp.user_id = me
           and c.kind = 'group'
           and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    insert into public.mls_group_commit_acknowledgements (
        receipt_id, user_id, device_id, group_id, epoch, commit_hash
    ) values (
        p_receipt_id, me, p_device_id, p_group_id, p_epoch, lower(p_commit_hash)
    )
    on conflict (receipt_id, user_id, device_id) do update
        set acknowledged_at = now(),
            group_id = excluded.group_id,
            epoch = excluded.epoch,
            commit_hash = excluded.commit_hash;
    return true;
end;
$$;

comment on function public.acknowledge_mls_group_commit(uuid, text, bigint, text, text) is
    'Records an idempotent recipient/device acknowledgement only after native Welcome processing; the exact DS receipt, epoch, group, and commit hash are required.';
revoke all on function public.acknowledge_mls_group_commit(uuid, text, bigint, text, text) from public, anon;
grant execute on function public.acknowledge_mls_group_commit(uuid, text, bigint, text, text) to authenticated;

notify pgrst, 'reload schema';
