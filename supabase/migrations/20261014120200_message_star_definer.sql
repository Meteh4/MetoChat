-- Copyright MetoChat contributors.
-- =============================================================================================
-- set_message_star runs as its owner (security definer).
--
-- `message_stars` only has a select policy: rows are written through set_message_star(), never
-- directly. The function was `security invoker`, so the insert ran as the caller and was rejected
-- by row-level security ("new row violates row-level security policy for table message_stars").
--
-- Running as the owner is safe here because the function itself enforces the rules: it writes
-- only for auth.uid() and only for a message in a conversation the caller participates in.
-- search_path is pinned to '' so the definer's session cannot be redirected.
-- =============================================================================================

create or replace function public.set_message_star(p_message_id uuid, p_starred boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target record;
begin
    select m.id, m.conversation_id
      into target
      from public.messages m
     where m.id = p_message_id
       and public.is_conversation_participant(m.conversation_id);

    if not found then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    if p_starred then
        insert into public.message_stars (user_id, message_id)
        values (me, target.id)
        on conflict (user_id, message_id) do nothing;
    else
        delete from public.message_stars
         where user_id = me and message_id = target.id;
    end if;
end;
$$;

comment on function public.set_message_star(uuid, boolean) is
    'Stars (true) or unstars (false) a message for the current user. Idempotent. Runs as owner; checks the caller itself.';

revoke execute on function public.set_message_star(uuid, boolean) from public, anon;
grant execute on function public.set_message_star(uuid, boolean) to authenticated;
