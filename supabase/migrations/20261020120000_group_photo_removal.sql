-- Copyright MetoChat contributors.
-- Group settings (ADR 0018): an administrator can take a group's photo away again.
--
-- `set_group_photo` only accepts a freshly uploaded object, so until now a photo could be replaced
-- but never removed. This RPC clears the path with the same checks; the existing
-- `conversations_after_group_photo_update` trigger refreshes every member, and the client deletes
-- the old object from `chat-media` afterwards (best effort, as it does when replacing one).

create or replace function public.remove_group_photo(p_conversation_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    perform 1 from public.conversations c
    where c.id = p_conversation_id and c.kind = 'group'
    for update;
    if not found or not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id and participant.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    if not exists (
        select 1 from public.conversation_participants participant
        where participant.conversation_id = p_conversation_id
          and participant.user_id = me
          and participant.role = 'admin'
    ) then
        raise exception 'group_permission_denied' using errcode = 'MC013';
    end if;

    update public.conversations
    set group_photo_path = null
    where id = p_conversation_id
      and group_photo_path is not null;
end;
$$;

revoke execute on function public.remove_group_photo(uuid) from public, anon;
grant execute on function public.remove_group_photo(uuid) to authenticated;

notify pgrst, 'reload schema';
