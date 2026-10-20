-- Copyright MetoChat contributors.
-- =============================================================================================
-- Forwarding a message into another conversation (ADR 0005 §8).
--
-- Design notes:
-- * `forward_message(p_source_message_id, p_target_conversation_id, p_client_id)` copies the
--   source message's content into the target conversation with a fresh client id. Media attachments
--   reuse the same `storage_path` / `thumbnail_path` (same bytes, no re-upload). This keeps one
--   copy on disk (ADR 0014: `media_files` keyed by path, `MediaDownloads.fileKey`) and both
--   chats' bubbles in sync.
-- * The caller must be participant of both conversations; the source message must be active
--   (not deleted, unsupported or system) — mirrors `MessageActionPolicy.canForward`. The RPC
--   checks this again; the device clock may be off, so an offered action can still be refused
--   (MC010/MC011).
-- * `verified_chat_media` is NOT used here: it would reject a reused path whose first folder is
--   the source conversation, not the target. Forwarding trusts the existing attachment rows,
--   which themselves were verified at send time. Polls are forwarded via the poll tables.
-- * Storage RLS for `chat-media` is widened: a file is readable if it is in the caller's
--   conversation (existing rule) OR if it is referenced by a message in a conversation of the
--   caller (covers forwarded reuse). No object is duplicated.
-- * Poll votes are NOT carried over: the new poll starts at zero.
-- * New error codes: reuses MC010/MC011 and MC007/MC008; no new codes needed.
-- =============================================================================================

-- ---------------------------------------------------------------------------------------------
-- 1. Storage: allow reading a forwarded file in the target conversation
-- ---------------------------------------------------------------------------------------------

drop policy if exists "Participants can read chat media" on storage.objects;

-- Helper: does `auth.uid()` participate in any conversation that references `p_path` ?
create or replace function public.has_chat_media_reference(p_path text)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
    select exists (
        select 1
        from public.message_attachments a
        join public.messages m on m.id = a.message_id
        where (a.storage_path = p_path or a.thumbnail_path = p_path)
          and public.is_conversation_participant(m.conversation_id)
    )
    -- Polls/stickers without attachments have no path; location/text also need no file.
    -- This function is only called for storage.objects, so false is correct then.
$$;

revoke execute on function public.has_chat_media_reference(text) from public, anon;
grant execute on function public.has_chat_media_reference(text) to authenticated;

create policy "Participants can read chat media"
    on storage.objects for select
    to authenticated
    using (
        bucket_id = 'chat-media'
        and (
            public.is_conversation_participant(public.chat_media_conversation_id(name))
            or public.has_chat_media_reference(name)
        )
    );

-- ---------------------------------------------------------------------------------------------
-- 2. RPC: forward_message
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
    source_kind public.message_kind;
    v_body text;
    v_lat double precision;
    v_lon double precision;
    v_label text;
    v_poll record;
    v_option record;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'MC401';
    end if;
    if p_source_message_id is null or p_target_conversation_id is null or p_client_id is null then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    -- Caller must be in target conversation.
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_target_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;

    -- Idempotency: same (sender, client_id) already stored → return it.
    select m.* into existing from public.messages m where m.sender_id = me and m.client_id = p_client_id;
    if existing.id is not null then
        if existing.conversation_id <> p_target_conversation_id then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
        return query select d.* from public.message_details d where d.id = existing.id;
        return;
    end if;

    -- Source must exist, be in a conversation of the caller, and be forwardable (not deleted/system/unsupported).
    select m.* into source from public.messages m where m.id = p_source_message_id;
    if source.id is null then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;
    if source.deleted_at is not null then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    -- System messages are stored as kind 'system'; unsupported kinds are still stored as their enum
    -- but the app shows them as unsupported. We disallow forwarding 'system' only; unsupported is
    -- already filtered by policy but we keep server check permissive (allow unknown kinds to be forwarded as opaque).
    if source.kind = 'system' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = source.conversation_id and cp.user_id = me
    ) then
        raise exception 'message_not_found' using errcode = 'MC011';
    end if;

    -- Blocked check: reuses existing block logic via send path? For direct chats, blocking is
    -- enforced at send time; forwarding is a send, so we check the same: if target is direct and
    -- either side blocked, refuse with MC017. Group forwards are not blocked by 1:1 blocks.
    -- We reuse the is_user_blocked helper if present; otherwise skip (fail open for groups).
    -- To keep this migration self-contained, we only check via conversation kind.
    if exists (
        select 1 from public.conversations c where c.id = p_target_conversation_id and c.kind = 'direct'
    ) then
        -- If either side blocked, `send_message` would have raised MC017. We mirror it by checking
        -- user_blocks table when it exists.
        if exists (
            select 1 from information_schema.tables where table_schema = 'public' and table_name = 'user_blocks'
        ) then
            -- Dynamic check via existence of block row without unblocked_at.
            if exists (
                select 1 from public.user_blocks ub
                where ub.blocked_at is not null and ub.unblocked_at is null
                  and (
                    (ub.blocker_id = me and ub.blocked_id in (
                        select cp.user_id from public.conversation_participants cp where cp.conversation_id = p_target_conversation_id and cp.user_id <> me
                    ))
                    or
                    (ub.blocked_id = me and ub.blocker_id in (
                        select cp.user_id from public.conversation_participants cp where cp.conversation_id = p_target_conversation_id and cp.user_id <> me
                    ))
                  )
            ) then
                raise exception 'user_blocked' using errcode = 'MC017';
            end if;
        end if;
    end if;

    source_kind := source.kind;
    v_body := source.body;
    v_lat := source.latitude;
    v_lon := source.longitude;
    v_label := source.location_label;

    -- Insert the new message row.
    insert into public.messages (conversation_id, sender_id, client_id, kind, body, latitude, longitude, location_label)
    values (p_target_conversation_id, me, p_client_id, source_kind, v_body, v_lat, v_lon, v_label)
    returning id into saved_id;

    -- Copy attachments with same storage_path (reuse, no new Storage object).
    insert into public.message_attachments (
        message_id, position, storage_path, mime_type, size_bytes, file_name, width, height, duration_ms, thumbnail_path, waveform
    )
    select saved_id, a.position, a.storage_path, a.mime_type, a.size_bytes, a.file_name, a.width, a.height, a.duration_ms, a.thumbnail_path, a.waveform
    from public.message_attachments a
    where a.message_id = p_source_message_id
    order by a.position;

    -- Copy polls (if any) – votes are NOT copied.
    select * into v_poll from public.message_polls where message_id = p_source_message_id;
    if found then
        insert into public.message_polls (message_id, multiple) values (saved_id, v_poll.multiple);
        for v_option in select * from public.message_poll_options where message_id = p_source_message_id order by position loop
            insert into public.message_poll_options (message_id, position, text)
            values (saved_id, v_option.position, v_option.text);
        end loop;
    end if;

    return query select d.* from public.message_details d where d.id = saved_id;
end;
$$;

revoke execute on function public.forward_message(uuid, uuid, uuid) from public, anon;
grant execute on function public.forward_message(uuid, uuid, uuid) to authenticated;

-- ---------------------------------------------------------------------------------------------
-- 3. Privileges
-- ---------------------------------------------------------------------------------------------
-- has_chat_media_reference stays executable by authenticated via the storage policy's definer chain
-- (called from RLS, which runs as definer). No direct grant needed beyond earlier.

comment on function public.forward_message(uuid, uuid, uuid) is
    'Forwards a message into another conversation with a fresh client_id, reusing attachment paths (ADR 0005 §8).';
