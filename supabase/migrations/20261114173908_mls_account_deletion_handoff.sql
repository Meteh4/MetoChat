-- P02 / ADR 0036 — let account erasure cross the MLS lifecycle boundary safely.
--
-- `mls_conversation_groups.created_by` and `mls_group_commit_events.sender_user_id` originally
-- used RESTRICT foreign keys to `profiles`. That was correct for ordinary profile deletion while
-- the MLS directory was being introduced, but it made the account-deletion RPC fail after it had
-- already removed the deleting user's conversation membership: a surviving group still named the
-- departing profile as its creator.
--
-- There are two different kinds of reference here and they must not be treated alike:
--   * `created_by` is directory provenance. For a surviving conversation it can be handed to a
--     deterministic surviving participant; a group with no surviving participant has no remaining
--     MLS consumer and its opaque directory row is removed.
--   * `sender_user_id` is part of the accepted commit's cryptographic sender binding. Rewriting it
--     to another member would make the stored commit claim a false sender and would make native
--     signature validation fail. The accepted event therefore keeps the opaque UUID after profile
--     erasure, and the live-profile foreign key is removed. The row is still write-protected: only
--     the validated commit RPC can create it, and that RPC sets the value from `auth.uid()`.
--
-- This migration changes no MLS ciphertext, group id, epoch, commit, Welcome, or sender binding.

-- An accepted commit can outlive the profile that originally authenticated it. Its sender UUID is
-- retained because OpenMLS recipients use the original account/device binding when validating the
-- commit; it is not a profile lookup or a permission grant.
alter table public.mls_group_commit_events
    drop constraint if exists mls_group_commit_events_sender_user_id_fkey;

comment on column public.mls_group_commit_events.sender_user_id is
    'Opaque account UUID carried by the accepted MLS sender binding. Deliberately not a live-profile foreign key: accepted commit history must remain processable after account deletion, and clients must not resolve this value as a profile.';

-- Transfer the non-cryptographic group-directory provenance before a profile disappears. This is a
-- trigger rather than code inside delete_account so every owner-driven profile deletion follows the
-- same invariant, including a future deletion RPC. The account-deletion RPC removes the departing
-- membership first, so the query naturally selects only survivors.
create or replace function public.handoff_mls_group_creator_before_profile_delete()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    v_conversation_id uuid;
    v_replacement uuid;
begin
    for v_conversation_id in
        select g.conversation_id
          from public.mls_conversation_groups g
         where g.created_by = old.id
         for update
    loop
        v_replacement := null;
        select cp.user_id
          into v_replacement
          from public.conversation_participants cp
         where cp.conversation_id = v_conversation_id
           and cp.user_id <> old.id
         order by cp.joined_at asc, cp.user_id asc
         limit 1;

        if v_replacement is null then
            -- The conversation has no surviving participant. Its MLS directory binding is
            -- unreachable and may be removed; accepted events cascade with the binding.
            delete from public.mls_conversation_groups
             where conversation_id = v_conversation_id;
        else
            -- `created_by` is provenance, not an authorization role. Do not rewrite commit sender
            -- identities; only hand the directory row to the first deterministic survivor.
            update public.mls_conversation_groups
               set created_by = v_replacement
             where conversation_id = v_conversation_id
               and created_by = old.id;
        end if;
    end loop;

    return old;
end;
$$;

comment on function public.handoff_mls_group_creator_before_profile_delete() is
    'Hands surviving MLS group-directory provenance to a deterministic participant before profile erasure; removes unreachable bindings when no participant remains. SECURITY DEFINER trigger helper, not a client RPC.';

revoke all on function public.handoff_mls_group_creator_before_profile_delete() from public, anon, authenticated;

drop trigger if exists handoff_mls_group_creator_before_profile_delete on public.profiles;
create trigger handoff_mls_group_creator_before_profile_delete
    before delete on public.profiles
    for each row
    execute function public.handoff_mls_group_creator_before_profile_delete();

-- The two invariants this migration establishes. The second check is intentionally a comment-level
-- policy rather than a SQL CHECK: an accepted sender UUID is allowed to outlive its profile by design.
do $$
begin
    if exists (
        select 1
          from pg_constraint
         where conrelid = 'public.mls_group_commit_events'::regclass
           and conname = 'mls_group_commit_events_sender_user_id_fkey'
    ) then
        raise exception 'MLS account-deletion handoff incomplete: sender profile FK still exists';
    end if;

    if not exists (
        select 1
          from pg_trigger
         where tgrelid = 'public.profiles'::regclass
           and tgname = 'handoff_mls_group_creator_before_profile_delete'
           and not tgisinternal
    ) then
        raise exception 'MLS account-deletion handoff incomplete: profile-delete trigger missing';
    end if;
end
$$;
