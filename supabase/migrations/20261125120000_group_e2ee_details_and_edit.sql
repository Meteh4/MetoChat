-- Group E2EE: the sealed columns of `message_details` and the group edit (ADR 0057).
--
-- A group row is a ciphertext plus an independent signature and the membership epoch its key
-- belongs to. Every message-facing RPC answers with `message_details`, and the client stores what
-- it gets back: without these two columns a reaction, a star or an edit on a group message would
-- replace the local copy with a row that no longer says it is a group message, and the next open
-- would look for a direct-chat key and fail. Appending is required — `create or replace view`
-- cannot reorder or remove columns.
--
-- The edit is the group counterpart of `edit_encrypted_message`: the device opens the row, changes
-- the body inside the envelope, seals it again for the group's *current* epoch and signs it. The
-- epoch must be current for the same reason it must be on a send: an edit sealed for an expired
-- epoch would be readable by a member who was removed after it.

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
                'body', left(
                    coalesce(
                        case
                            when r.kind = 'text'
                                 and r.deleted_at is null
                                 and nullif(btrim(r.link_preview ->> 'title'), '') is not null
                                 and btrim(r.body) ~* '^https?://[^[:space:]]+$'
                            then btrim(r.link_preview ->> 'title')
                        end,
                        r.body,
                        r.location_label
                    ),
                    200
                ),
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
    ) as poll,
    coalesce(
        (
            select jsonb_agg(n.user_id order by n.created_at, n.user_id)
            from public.message_mentions n
            where n.message_id = m.id
        ),
        '[]'::jsonb
    ) as mentioned_user_ids,
    case when m.deleted_at is null then m.link_preview end as link_preview,
    -- The sealed columns (ADR 0048). Everything this view feeds — a page of messages, a sync of
    -- what changed, the row an edit or a reaction answers with — is also how a device learns that
    -- a message changed; without these four, a reaction on a sealed message would hand the client
    -- a row it can no longer decrypt, and the local copy would be overwritten with nothing.
    m.is_encrypted,
    m.ciphertext,
    m.nonce,
    m.sender_key_id,
    -- The group-seal columns (ADR 0057), appended for the same reason as the four above: a sync, a
    -- reaction, a star or an edit hands the client the row it stores, so a group row that came back
    -- without its signature and epoch would lose the only markers that say it is a group ciphertext.
    m.signature,
    m.group_epoch
from public.messages m;

-- Replaces the ciphertext of an own, signed group message. The row keeps its id, its reply links
-- and its reaction; only the sealed payload, its signature and its epoch change.
create function public.edit_group_encrypted_message(
    p_message_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
    p_signature text,
    p_epoch integer
)
returns setof public.message_details
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    current_epoch integer;
begin
    select c.kind, c.group_e2ee_enabled, c.group_sender_key_version
    into conversation_kind, encryption_enabled, current_epoch
    from public.conversations c
    where c.id = target.conversation_id
    for update;

    if target.sender_id <> auth.uid()
        or target.deleted_at is not null
        or not target.is_encrypted
        or target.group_epoch is null
        or target.kind = 'system'
        or target.created_at < now() - interval '15 minutes' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    -- No plaintext fallback: an edit is either a signed ciphertext of the current epoch or refused.
    if not encryption_enabled then
        raise exception 'group_encryption_unavailable' using errcode = 'EG014';
    end if;
    if p_ciphertext is null or p_ciphertext = '' or char_length(p_ciphertext) > 65536
        or p_nonce is null or p_nonce = '' or char_length(p_nonce) > 256
        or p_sender_key_id is null or p_sender_key_id = '' or char_length(p_sender_key_id) > 256
        or p_signature is null or p_signature = '' or char_length(p_signature) > 2048
        or p_epoch is null or p_epoch <= 0 then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if p_epoch <> current_epoch then
        raise exception 'stale_group_epoch' using errcode = 'EG011';
    end if;

    update public.messages
    set ciphertext = p_ciphertext,
        nonce = p_nonce,
        sender_key_id = p_sender_key_id,
        signature = p_signature,
        group_epoch = p_epoch,
        edited_at = now(),
        updated_at = now()
    where id = target.id;

    -- A reply quotes what the message says, so the quotes of it are stale now.
    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return query select d.* from public.message_details d where d.id = target.id;
end;
$$;

revoke execute on function public.edit_group_encrypted_message(uuid, text, text, text, text, integer) from public, anon;
grant execute on function public.edit_group_encrypted_message(uuid, text, text, text, text, integer) to authenticated;

notify pgrst, 'reload schema';
