-- Copyright MetoChat contributors.
-- =============================================================================================
-- Polls, part 2 of 2: tables, creating and voting, and reading.
--
-- A poll is a message of kind `poll`: its body is the question, its options and the choice mode
-- are in the tables below. Creating and voting go through functions (no direct writes):
--   * create_poll(...): 2 to 10 options, each 1 to 100 characters, distinct; one or many answers.
--   * vote_poll(message, options): replaces the signed-in user's votes on the poll. A single
--     choice poll takes at most one option; an empty list withdraws the vote.
-- Voting bumps the message's `updated_at`, so every participant's cache picks up the new counts.
-- Votes are visible to the participants of the conversation (their counts are shown to all).
-- `message_details` gains the poll as its last column; existing readers keep working.
-- =============================================================================================

create table public.message_polls (
    message_id uuid primary key references public.messages (id) on delete cascade,
    multiple boolean not null default false
);

create table public.message_poll_options (
    id uuid primary key default gen_random_uuid(),
    message_id uuid not null references public.messages (id) on delete cascade,
    position integer not null check (position >= 0),
    text text not null check (char_length(text) between 1 and 100 and text ~ '[^[:space:]]'),
    constraint message_poll_options_position_key unique (message_id, position)
);

create table public.message_poll_votes (
    option_id uuid not null references public.message_poll_options (id) on delete cascade,
    message_id uuid not null references public.messages (id) on delete cascade,
    user_id uuid not null references auth.users (id) on delete cascade,
    created_at timestamptz not null default now(),
    primary key (option_id, user_id)
);

create index message_poll_votes_message_user_idx on public.message_poll_votes (message_id, user_id);

alter table public.message_polls enable row level security;
alter table public.message_poll_options enable row level security;
alter table public.message_poll_votes enable row level security;

create policy "Participants can read polls"
    on public.message_polls for select to authenticated
    using (exists (
        select 1
        from public.messages m
        join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        where m.id = message_polls.message_id
          and cp.user_id = (select auth.uid())
    ));

create policy "Participants can read poll options"
    on public.message_poll_options for select to authenticated
    using (exists (
        select 1
        from public.messages m
        join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        where m.id = message_poll_options.message_id
          and cp.user_id = (select auth.uid())
    ));

create policy "Participants can read poll votes"
    on public.message_poll_votes for select to authenticated
    using (exists (
        select 1
        from public.messages m
        join public.conversation_participants cp on cp.conversation_id = m.conversation_id
        where m.id = message_poll_votes.message_id
          and cp.user_id = (select auth.uid())
    ));

revoke all on public.message_polls from anon;
revoke all on public.message_poll_options from anon;
revoke all on public.message_poll_votes from anon;
grant select on public.message_polls to authenticated;
grant select on public.message_poll_options to authenticated;
grant select on public.message_poll_votes to authenticated;

-- -----------------------------------------------------------------------------------------
-- create_poll: the same contract as send_message (participant, retry by client id, reply).
-- -----------------------------------------------------------------------------------------
create or replace function public.create_poll(
    p_conversation_id uuid,
    p_client_id uuid,
    p_question text,
    p_options text[],
    p_multiple boolean,
    p_reply_to_id uuid default null
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    existing public.messages;
    saved_id uuid;
    option_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_client_id is null or p_question is null or p_multiple is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- A retry after a lost response: return what was stored.
    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    option_count := coalesce(cardinality(p_options), 0);
    if p_question !~ '[^[:space:]]' or char_length(p_question) > 300
        or option_count not between 2 and 10
        or exists (
            select 1
            from unnest(p_options) as o(value)
            where o.value is null or o.value !~ '[^[:space:]]' or char_length(o.value) > 100
        )
        or (select count(distinct btrim(o.value)) from unnest(p_options) as o(value)) <> option_count then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    -- A reply quotes a message of the same conversation that still exists for everyone.
    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages r
        where r.id = p_reply_to_id
          and r.conversation_id = p_conversation_id
          and r.deleted_at is null
    ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, body, reply_to_id
    )
    values (p_conversation_id, me, p_client_id, 'poll', p_question, p_reply_to_id)
    returning id into saved_id;

    insert into public.message_polls (message_id, multiple) values (saved_id, p_multiple);

    insert into public.message_poll_options (message_id, position, text)
    select saved_id, t.ordinality - 1, btrim(t.value)
    from unnest(p_options) with ordinality as t(value, ordinality);

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

-- -----------------------------------------------------------------------------------------
-- vote_poll: replaces the signed-in user's votes on a poll.
-- -----------------------------------------------------------------------------------------
create or replace function public.vote_poll(p_message_id uuid, p_option_ids uuid[])
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    target public.messages;
    is_multiple boolean;
    chosen uuid[] := coalesce(p_option_ids, '{}'::uuid[]);
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;

    select m.* into target
    from public.messages m
    where m.id = p_message_id
      and m.kind = 'poll'
      and m.deleted_at is null;
    if target.id is null or not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = target.conversation_id
          and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    select p.multiple into is_multiple
    from public.message_polls p
    where p.message_id = p_message_id;

    if (not is_multiple and cardinality(chosen) > 1)
        or exists (
            select 1
            from unnest(chosen) as c(id)
            where not exists (
                select 1
                from public.message_poll_options o
                where o.id = c.id
                  and o.message_id = p_message_id
            )
        ) then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    delete from public.message_poll_votes v
    where v.message_id = p_message_id
      and v.user_id = me;

    insert into public.message_poll_votes (option_id, message_id, user_id)
    select distinct c.id, p_message_id, me
    from unnest(chosen) as c(id);

    update public.messages
    set updated_at = now()
    where id = p_message_id;
end;
$$;

revoke execute on function public.create_poll(uuid, uuid, text, text[], boolean, uuid) from public, anon;
grant execute on function public.create_poll(uuid, uuid, text, text[], boolean, uuid) to authenticated;
revoke execute on function public.vote_poll(uuid, uuid[]) from public, anon;
grant execute on function public.vote_poll(uuid, uuid[]) to authenticated;

-- -----------------------------------------------------------------------------------------
-- message_details gains `poll` (the last column): the question's options with their counts
-- and whether the signed-in user chose them. Every other column is unchanged.
-- -----------------------------------------------------------------------------------------
create or replace view public.message_details
with (security_invoker = true)
as
select
    m.id,
    m.conversation_id,
    m.sender_id,
    m.client_id,
    m.kind,
    m.body,
    m.latitude,
    m.longitude,
    m.location_label,
    m.created_at,
    coalesce(
        (
            select jsonb_agg(
                jsonb_strip_nulls(
                    jsonb_build_object(
                        'position', a.position,
                        'storage_path', a.storage_path,
                        'mime_type', a.mime_type,
                        'size_bytes', a.size_bytes,
                        'file_name', a.file_name,
                        'width', a.width,
                        'height', a.height,
                        'duration_ms', a.duration_ms,
                        'thumbnail_path', a.thumbnail_path,
                        'waveform', a.waveform
                    )
                )
                order by a.position
            )
            from public.message_attachments a
            where a.message_id = m.id
        ),
        '[]'::jsonb
    ) as attachments,
    m.reply_to_id,
    m.edited_at,
    m.deleted_at,
    m.updated_at,
    (
        select jsonb_strip_nulls(
            jsonb_build_object(
                'id', r.id,
                'sender_id', r.sender_id,
                'kind', r.kind,
                'body', left(coalesce(r.body, r.location_label), 200),
                'deleted', r.deleted_at is not null,
                'file_name', first_file.file_name,
                'duration_ms', first_file.duration_ms,
                'thumbnail_path', first_file.thumbnail_path
            )
        )
        from public.messages r
        left join lateral (
            select
                a.file_name,
                a.duration_ms,
                case
                    when r.kind = 'video' then a.thumbnail_path
                    when r.kind in ('image', 'multi_image') then a.storage_path
                end as thumbnail_path
            from public.message_attachments a
            where a.message_id = r.id
            order by a.position
            limit 1
        ) first_file on true
        where r.id = m.reply_to_id
    ) as reply_to,
    coalesce(
        (
            select jsonb_agg(
                jsonb_build_object('user_id', x.user_id, 'emoji', x.emoji)
                order by x.created_at, x.user_id
            )
            from public.message_reactions x
            where x.message_id = m.id
        ),
        '[]'::jsonb
    ) as reactions,
    exists (
        select 1
        from public.message_stars s
        where s.message_id = m.id
          and s.user_id = (select auth.uid())
    ) as starred,
    (
        select jsonb_build_object(
            'multiple', p.multiple,
            'options', coalesce(
                (
                    select jsonb_agg(
                        jsonb_build_object(
                            'id', o.id,
                            'text', o.text,
                            'position', o.position,
                            'votes', (
                                select count(*)
                                from public.message_poll_votes v
                                where v.option_id = o.id
                            ),
                            'selected', exists (
                                select 1
                                from public.message_poll_votes v
                                where v.option_id = o.id
                                  and v.user_id = (select auth.uid())
                            )
                        )
                        order by o.position
                    )
                    from public.message_poll_options o
                    where o.message_id = m.id
                ),
                '[]'::jsonb
            )
        )
        from public.message_polls p
        where p.message_id = m.id
    ) as poll
from public.messages m;
