-- Copyright MetoChat contributors.
-- =============================================================================================
-- Personal message stars: each user can star messages for their own starred list. Stars are
-- private: nobody else learns that a message was starred.
--
-- Design notes:
-- * A star is a row in `message_stars`, keyed by (user_id, message_id). Only the owner can read,
--   add or remove it; the rows are written through set_message_star().
-- * The starred list is read through get_starred_messages(), which returns message_details rows so
--   the app reuses its message mapper. It applies the same visibility rules as the chat: deleted
--   messages, messages the user hid, and messages from before the user cleared the chat are left out.
-- * Stars are not Message changes: starring does not bump messages.updated_at and does not reach
--   other participants.
-- * New error code (keep in sync with `core/data/.../common/RemoteErrorCodes.kt`):
--     MC011 message_not_found   no such message in a conversation of the user (existing code)
-- =============================================================================================

create table public.message_stars (
    user_id uuid not null references public.profiles (id) on delete cascade,
    message_id uuid not null references public.messages (id) on delete cascade,
    starred_at timestamptz not null default now(),
    primary key (user_id, message_id)
);

comment on table public.message_stars is
    'Messages a user starred for their own list. Private to that user. Written only through set_message_star().';

create index message_stars_user_time_idx on public.message_stars (user_id, starred_at desc);

alter table public.message_stars enable row level security;

create policy "Users can read their own stars"
    on public.message_stars for select
    to authenticated
    using (user_id = (select auth.uid()));

-- ---------------------------------------------------------------------------------------------
-- set_message_star: stars or unstars a message for the current user.
-- ---------------------------------------------------------------------------------------------
create function public.set_message_star(p_message_id uuid, p_starred boolean)
returns void
language plpgsql
security invoker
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
    'Stars (true) or unstars (false) a message for the current user. Idempotent.';

-- ---------------------------------------------------------------------------------------------
-- get_starred_messages: the current user's starred messages, newest first, with cursor paging.
-- ---------------------------------------------------------------------------------------------
create function public.get_starred_messages(
    p_before timestamptz default null,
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
       and (p_before is null or d.created_at < p_before)
     order by d.created_at desc
     limit least(greatest(p_limit, 1), 100);
$$;

comment on function public.get_starred_messages(timestamptz, integer) is
    'The current user''s starred messages visible to them, newest first. Cursor: created_at of the last row.';

revoke all on public.message_stars from anon;
grant select on public.message_stars to authenticated;

revoke execute on function public.set_message_star(uuid, boolean) from public, anon;
grant execute on function public.set_message_star(uuid, boolean) to authenticated;

revoke execute on function public.get_starred_messages(timestamptz, integer) from public, anon;
grant execute on function public.get_starred_messages(timestamptz, integer) to authenticated;
