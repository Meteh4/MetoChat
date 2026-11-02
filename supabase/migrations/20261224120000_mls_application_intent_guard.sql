-- The old epoch is not a valid application-send window once a membership Commit has been
-- reserved, even before its opaque wire is published. The app and state RPC already refuse
-- pending transitions; enforce the same invariant for INSERTs, including privileged writers.
-- A sender holding the conversation write lock serializes with the add/remove reservation RPCs.
-- The existing application Commit trigger also locks this conversation before this trigger runs.
-- Exact retries use the immutable pre-existing row and never INSERT a second ciphertext.
create function public.reject_mls_application_during_membership_intent()
returns trigger language plpgsql security definer set search_path = '' as $$
begin
    if exists (select 1 from public.mls_group_removal_intents r
        where r.conversation_id = new.conversation_id and r.from_epoch = new.epoch)
        or exists (select 1 from public.mls_group_addition_intents a
        where a.conversation_id = new.conversation_id and a.from_epoch = new.epoch)
    then
        raise exception 'mls_membership_pending' using errcode = 'ML037';
    end if;
    return new;
end;
$$;
create trigger mls_application_membership_intent_guard
    before insert on public.mls_application_messages
    for each row execute function public.reject_mls_application_during_membership_intent();
revoke execute on function public.reject_mls_application_during_membership_intent()
    from public, anon, authenticated;
