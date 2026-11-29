-- ISOLATED EXPERIMENT ONLY: not a migration, not wired to any client, do not deploy.
-- Exact receipt recovery for an ordinary already-accepted Commit. A zero-row result is
-- UNKNOWN: a transaction could still be in flight, or the request could differ. This
-- does not reserve operation IDs, rotate a group, recover native staging or prove MLS.
create function public.draft_exact_mls_commit_receipt(
    p_conversation_id uuid,
    p_group_id text,
    p_epoch bigint,
    p_commit text,
    p_commit_hash text,
    p_welcome text,
    p_sender_device_id text,
    p_key_packages text[],
    p_claimed_prior_epoch bigint,
    p_supersedes_seq bigint
) returns table (
    receipt_id uuid,
    group_id text,
    epoch bigint,
    commit_seq bigint,
    claimed_prior_epoch bigint,
    supersedes_seq bigint,
    commit_hash text,
    accepted_at timestamptz
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    requested_packages text[] := coalesce(p_key_packages, '{}'::text[]);
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_conversation_id is null
       or p_group_id is null or char_length(p_group_id) not between 1 and 512
       or p_epoch is null or p_epoch < 1
       or p_claimed_prior_epoch is null or p_claimed_prior_epoch < 0
       or p_claimed_prior_epoch = 9223372036854775807
       or p_epoch <> p_claimed_prior_epoch + 1
       or p_supersedes_seq is not null and p_supersedes_seq < 1
       or p_commit is null or char_length(p_commit) not between 1 and 6000000
       or p_commit_hash is null or p_commit_hash !~ '^[0-9a-fA-F]{64}$'
       or p_welcome is null or char_length(p_welcome) > 6000000
       or p_sender_device_id is null
       or p_sender_device_id !~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$'
       or cardinality(requested_packages) > 64
       or coalesce(array_ndims(requested_packages), 1) <> 1
       or exists (select 1 from unnest(requested_packages) as package(value)
                   where package.value is null or char_length(package.value) not between 1 and 400000)
    then
        raise exception 'invalid_mls_commit' using errcode = 'EM016';
    end if;
    -- Current membership and active sender device are prerequisites. A revocation or
    -- removal intentionally denies lookup; resolving that availability trade-off requires
    -- a separate security policy. Knowing another participant's request is insufficient.
    -- The device ID is a caller-supplied field, NOT device authentication: another session
    -- of the same account can assert that active ID and present the same request bytes.
    if not exists (
        select 1 from public.conversation_participants cp
        join public.conversations c on c.id = cp.conversation_id
        where cp.conversation_id = p_conversation_id and cp.user_id = me
          and c.kind = 'group' and c.group_e2ee_enabled
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if not exists (
        select 1 from public.mls_devices d
        where d.user_id = me and d.device_id = p_sender_device_id and d.lifecycle = 'active'
    ) then
        raise exception 'device_not_active' using errcode = 'EE025';
    end if;
    -- No current-group check: historical lookup is deliberately distinct from transition
    -- authorization. Existing production FKs still prevent a simple binding replacement.
    -- Stored-field equality, not hash alone, binds the response to the candidate. Hash case
    -- and null/empty packages are normalized; callers must provide the derived prior epoch.
    return query
    select e.id, e.group_id, e.epoch, e.commit_seq, e.claimed_prior_epoch,
           e.supersedes_seq, e.commit_hash, e.accepted_at
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.group_id = p_group_id
       and e.sender_user_id = me
       and e.sender_device_id = p_sender_device_id
       and e.epoch = p_epoch
       and e.claimed_prior_epoch = p_claimed_prior_epoch
       and e.supersedes_seq is not distinct from p_supersedes_seq
       and e.commit_hash = lower(p_commit_hash)
       and e.commit = p_commit
       and e.welcome = p_welcome
       and e.key_packages = requested_packages;
end;
$$;
revoke all on function public.draft_exact_mls_commit_receipt(uuid,text,bigint,text,text,text,text,text[],bigint,bigint) from public, anon, authenticated;
grant execute on function public.draft_exact_mls_commit_receipt(uuid,text,bigint,text,text,text,text,text[],bigint,bigint) to authenticated;
