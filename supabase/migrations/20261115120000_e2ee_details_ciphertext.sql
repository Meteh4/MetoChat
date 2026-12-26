-- The sealed columns of `message_details` (ADR 0048).
--
-- `message_details` is the shape every message-facing RPC answers with: a page of a conversation,
-- a sync of what changed since the last one (`get_message_changes`), the row `edit_message`,
-- `edit_encrypted_message`, the reaction and the star RPCs return. It was written before E2EE and
-- carries only the plaintext columns, so a sealed row came back with `is_encrypted` absent and no
-- ciphertext.
--
-- That is not cosmetic. The client stores whatever the sync returns: a changed sealed message would
-- arrive as "empty, not encrypted", which maps to no content at all, and the stored ciphertext —
-- the only copy on this device — would be replaced by it. A reaction on an encrypted message would
-- have made the message unreadable until a full refetch, and the sender's own edit would have come
-- back without the ciphertext it just sealed.
--
-- The four columns are appended at the end, which is what `create or replace view` allows, so every
-- function already returning `setof message_details` picks them up untouched. The view is
-- `security_invoker`, so the ciphertext is readable only by the participants of the conversation
-- (the `messages` policies), exactly like `get_encrypted_messages`.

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
    m.sender_key_id
from public.messages m;
