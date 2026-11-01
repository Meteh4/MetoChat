-- Add a composite (created_at, id) cursor for the legacy side of the mixed MLS/legacy
-- starred-message screen. The old timestamp-only RPC remains for older clients; neither RPC
-- reads the MLS application relay, native SQLCipher preferences, or decrypted content.
--
-- This is additive only: no message, star, participant, or Storage row is changed.
create function public.get_starred_messages_page(
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 30
)
returns setof public.message_details
language sql
stable
security invoker
set search_path = ''
as $$
    select d.*
      from public.message_stars s
      join public.messages m on m.id = s.message_id
      join public.message_details d on d.id = m.id
      join public.conversation_participants cp
        on cp.conversation_id = m.conversation_id
       and cp.user_id = (select auth.uid())
     where s.user_id = (select auth.uid())
       and m.deleted_at is null
       and (cp.cleared_at is null or m.created_at > cp.cleared_at)
       and not exists (
           select 1
             from public.message_hidden h
            where h.user_id = (select auth.uid())
              and h.message_id = m.id
       )
       and (
           (p_before_created_at is null and p_before_id is null)
           or (p_before_created_at is not null and p_before_id is not null
               and (d.created_at, d.id) < (p_before_created_at, p_before_id))
       )
     order by d.created_at desc, d.id desc
     limit least(greatest(coalesce(p_limit, 30), 1), 100);
$$;

comment on function public.get_starred_messages_page(timestamptz, uuid, integer) is
    'Visible legacy stars for the authenticated user, strictly before a (created_at, id) cursor; never MLS native stars.';

revoke execute on function public.get_starred_messages_page(timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.get_starred_messages_page(timestamptz, uuid, integer)
    to authenticated;
