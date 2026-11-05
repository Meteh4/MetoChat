-- The prior 20270115 migration retains device-bound activated Commit hints; the existing
-- ordered feed still delivers each signed wire. For an EXACT same-roster self-update only,
-- a recipient may process that native Commit and application backlog later. Requiring every
-- online ACK would unnecessarily
-- freeze the author and other current devices on an offline, unchanged member.
--
-- Do not relax changed membership or the per-target Welcome ACK gate here: an initial or
-- successor Welcome can become permanently inaccessible after a later membership change.
-- SQL receipts cannot attest OpenMLS validity. The author must first durably persist its own
-- signed transition and ACK its exact recipient row; all row counts and live roster/epoch
-- checks remain, and there is no server-initiated rotation or forged recipient ACK.
-- This migration alone cannot rejoin an erased installation or restore old history.

create or replace function public.activate_mls_epoch_commit(p_sender_device_id text,
    p_conversation_id uuid, p_commit_id uuid)
returns boolean language plpgsql security definer set search_path = '' as $$
declare
    me uuid := auth.uid();
    session_id uuid := public.require_auth_session();
    saved public.mls_epoch_commits%rowtype;
    state public.mls_conversation_sessions%rowtype;
    current_revision integer;
    retained_count integer;
    target_count integer;
    expected_count integer;
begin
    perform 1 from public.mls_device_directory d
    join public.device_sessions ds on ds.user_id = d.user_id and ds.device_id = d.device_id
    join auth.sessions a on a.id = ds.auth_session_id and a.user_id = ds.user_id
    where d.user_id = me and d.device_id = p_sender_device_id and d.revoked_at is null
      and ds.auth_session_id = session_id and ds.revoked_at is null
    for share of d, ds, a;
    if not found then raise exception 'mls_device_session_required' using errcode = 'ML002'; end if;
    select c.group_sender_key_version into current_revision from public.conversations c
    where c.id = p_conversation_id for update;
    if not found or not exists (select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me)
    then raise exception 'conversation_not_found' using errcode = 'ML006'; end if;
    select c.* into saved from public.mls_epoch_commits c
    where c.conversation_id = p_conversation_id and c.commit_id = p_commit_id for update;
    if not found or saved.sender_id <> me or saved.sender_device_id <> p_sender_device_id then
        raise exception 'mls_commit_not_found' using errcode = 'ML034'; end if;
    select s.* into state from public.mls_conversation_sessions s
    where s.conversation_id = p_conversation_id for update;
    if not found or not state.enabled or state.group_id <> saved.group_id then
        raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    if saved.activated_at is not null then
        if state.epoch = saved.to_epoch and state.roster = saved.to_roster and
            state.membership_revision = saved.to_membership_revision
        then return true; end if;
        raise exception 'mls_epoch_changed' using errcode = 'ML015';
    end if;
    if state.epoch <> saved.from_epoch or state.roster <> saved.from_roster or
        state.membership_revision <> saved.from_membership_revision or
        current_revision is distinct from saved.to_membership_revision
    then raise exception 'mls_epoch_changed' using errcode = 'ML015'; end if;
    perform 1 from public.mls_directory_revisions r
    join public.conversation_participants cp on cp.user_id = r.user_id
    where cp.conversation_id = p_conversation_id for share of r;
    if public.current_mls_wire_roster(p_conversation_id) <> saved.to_roster then
        raise exception 'mls_roster_changed' using errcode = 'ML017'; end if;
    select count(*)::integer into expected_count from jsonb_array_elements(saved.from_roster) old_member
        where exists (select 1 from jsonb_array_elements(saved.to_roster) new_member
            where new_member ->> 'user_id' = old_member ->> 'user_id' and
                new_member ->> 'device_id' = old_member ->> 'device_id' and
                new_member ->> 'signature_key' = old_member ->> 'signature_key');
    -- A privileged accidental deletion of a receipt row is not permission to skip a device.
    select count(*)::integer into retained_count from public.mls_epoch_commit_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    select count(*)::integer into target_count from public.mls_epoch_welcome_recipients r
    where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch;
    -- The author must ALWAYS have durably merged its own native Commit before activation.
    -- SQL can see only its exact routing receipt, not cryptographic state. A missing author row
    -- is not a shortcut even if the total recipient count was forged back to the expected size.
    if retained_count <> expected_count or target_count <> jsonb_array_length(saved.welcome_recipients) or
        -- Counts alone do not prove the exact original recipients survived a privileged
        -- mutation. Every retained leaf must still have its OWN durable routing row.
        exists (select 1 from jsonb_array_elements(saved.from_roster) old_member
            where exists (select 1 from jsonb_array_elements(saved.to_roster) new_member
                where new_member ->> 'user_id' = old_member ->> 'user_id' and
                    new_member ->> 'device_id' = old_member ->> 'device_id' and
                    new_member ->> 'signature_key' = old_member ->> 'signature_key')
              and not exists (select 1 from public.mls_epoch_commit_recipients r
                  where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                      r.user_id = (old_member ->> 'user_id')::uuid and
                      r.device_id = old_member ->> 'device_id')) or
        exists (select 1 from jsonb_array_elements(saved.welcome_recipients) target
            where not exists (select 1 from public.mls_epoch_welcome_recipients r
                where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                    r.user_id = (target ->> 'user_id')::uuid and
                    r.device_id = target ->> 'device_id' and
                    r.package_ref = target ->> 'package_ref')) or
        not exists (select 1 from public.mls_epoch_commit_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.user_id = me and r.device_id = p_sender_device_id and
                r.acknowledged_at is not null) or
        exists (select 1 from public.mls_epoch_welcome_recipients r
            where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                r.acknowledged_at is null) or
        -- Only a STRICT unchanged-roster, unchanged-revision, no-Welcome self-update may
        -- progress ahead of retained devices. Every changed-membership Commit still requires
        -- EVERY retained recipient's ACK (and every new target's Welcome ACK).
        ((saved.from_roster is distinct from saved.to_roster or
            saved.from_membership_revision is distinct from saved.to_membership_revision or
            saved.welcome_recipients is distinct from '[]'::jsonb or
            saved.welcome_wire is not null) and
            exists (select 1 from public.mls_epoch_commit_recipients r
                where r.conversation_id = p_conversation_id and r.from_epoch = saved.from_epoch and
                    r.acknowledged_at is null))
    then raise exception 'mls_commit_incomplete' using errcode = 'ML035'; end if;
    update public.mls_epoch_commits c set activated_at = now()
    where c.conversation_id = p_conversation_id and c.from_epoch = saved.from_epoch;
    update public.mls_conversation_sessions s set epoch = saved.to_epoch,
        membership_revision = saved.to_membership_revision, roster = saved.to_roster
    where s.conversation_id = p_conversation_id;
    return true;
end;
$$;
revoke execute on function public.activate_mls_epoch_commit(text, uuid, uuid)
    from public, anon, authenticated;
grant execute on function public.activate_mls_epoch_commit(text, uuid, uuid) to authenticated;

comment on function public.activate_mls_epoch_commit(text,uuid,uuid) is
    'Activate an exact native-author-ACKed, unchanged-roster self-update without requiring offline retained device ACKs. Changed membership still requires all retained Commit and target Welcome ACKs; SQL cannot verify MLS signatures.';
