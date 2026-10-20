-- Copyright MetoChat contributors.
-- =============================================================================================
-- Forwarding a message into another conversation (ADR 0005 §8)
--
-- A forward is a message the forwarder sends into a conversation of their own: a fresh client id
-- (so a retried forward is stored once), the source's content copied verbatim, and none of the
-- source's own history — no reply quote, no edit time, no reactions, no star, no poll votes.
--
-- Two paths, split by whether the message carries a file:
--   * text, location, poll and a bundled sticker carry none, so this RPC copies the stored row in
--     one round trip and the copy is exact (poll options keep their order, a location its point
--     and label, a bundled sticker its id).
--   * a message whose bytes live in Storage (photos, albums, videos, voice notes, audio files,
--     documents, uploaded stickers) is forwarded by the app through the ordinary send path: it
--     downloads the source file and uploads its own copy into the target's own folder
--     (<target conversation>/<forwarder>/<client id>/). `message_attachments` therefore keeps one
--     row per file (its `storage_path` stays unique), `verified_chat_media`, the Storage policies
--     and "delete for everyone" stay exactly as they are, and a forwarded file is queued with
--     every other send when the device is offline (R-OFF-5).
--
-- Checks, in the order they run: the caller is signed in (MC401); the three ids are there
-- (MC008); the caller is in the target conversation (MC007); a repeated client id answers with the
-- stored message, and with MC008 when that message belongs to another conversation; the source
-- exists and is in a conversation of the caller (MC011); the source is not a tombstone, not a
-- server-authored membership event and not a message with a file (MC010). A direct chat where
-- either side has blocked the other is refused by the `messages_refuse_blocked` trigger on the
-- insert below (MC017), the way `send_message` is refused: blocks are enforced by triggers, not by
-- the code that writes the row (PROJECT_RULES §8.3).
--
-- The insert also inherits everything a send inherits, because it is a plain `messages` row:
-- `handle_message_inserted` moves the conversation's last activity and signals its participants,
-- and `handle_message_notification` pushes it (20261008200000, 20261016120000).
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. RPC: forward_message
-- ---------------------------------------------------------------------------------------------

create or replace function public.forward_message(
    p_source_message_id uuid,
    p_target_conversation_id uuid,
    p_client_id uuid
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    source public.messages;
    existing public.messages;
    saved_id uuid;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_source_message_id is null or p_target_conversation_id is null or p_client_id is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    -- The target has to be a conversation of the caller: forwarding writes, it does not only read.
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_target_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- A retried forward keeps its client id, so the second call answers with the first message
    -- instead of storing a copy of it (the app generates one id per attempt and reuses it).
    select m.* into existing
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_target_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    select m.* into source from public.messages m where m.id = p_source_message_id;

    -- A message of a conversation the caller is not in does not exist as far as they are
    -- concerned: the same answer as for an unknown id, so membership is never revealed.
    if source.id is null or not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = source.conversation_id
          and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    -- What this RPC does not copy: a tombstone, a membership event the server authored, and any
    -- message that carries a file — the kinds that always do, and an uploaded sticker, which is a
    -- `sticker` with an attachment row where a bundled one has its id in the body. Those go
    -- through `send_message` with a copy of the file (MC010, like every other refused action).
    if source.deleted_at is not null
       or source.kind in ('system', 'image', 'multi_image', 'video', 'audio', 'audio_file', 'document')
       or exists (
           select 1 from public.message_attachments a where a.message_id = source.id
       )
    then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    begin
        insert into public.messages (
            conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label
        )
        values (
            p_target_conversation_id, me, p_client_id, source.kind, source.body,
            source.latitude, source.longitude, source.location_label
        )
        returning id into saved_id;

        -- A poll travels with its question (the message body) and its options, in their order;
        -- its votes stay behind, so the copy starts at zero (20261015120100_polls.sql).
        insert into public.message_polls (message_id, multiple)
        select saved_id, p.multiple
        from public.message_polls p
        where p.message_id = source.id;

        insert into public.message_poll_options (message_id, position, text)
        select saved_id, o.position, o.text
        from public.message_poll_options o
        where o.message_id = source.id;
    exception
        when unique_violation then
            -- Either the same client id raced with itself (answer with the row that won) or the
            -- source was stored twice under one client id, which the app must not do (MC008).
            select m.* into existing
            from public.messages m
            where m.sender_id = me
              and m.client_id = p_client_id;
            if existing.id is null or existing.conversation_id <> p_target_conversation_id then
                raise exception 'invalid_message' using errcode = 'MC008';
            end if;
            return query select d.* from public.message_details d where d.id = existing.id;
            return;
    end;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

comment on function public.forward_message(uuid, uuid, uuid) is
    'Copies an active message that carries no file into another conversation of the caller with a '
    'fresh client id (ADR 0005 §8). A message with a file is forwarded by the app through '
    'send_message, which uploads its own copy into the target''s folder.';

-- ---------------------------------------------------------------------------------------------
-- 2. Privileges: the RPC is for signed-in users only
-- ---------------------------------------------------------------------------------------------

revoke execute on function public.forward_message(uuid, uuid, uuid) from public, anon;
grant execute on function public.forward_message(uuid, uuid, uuid) to authenticated;

notify pgrst, 'reload schema';
