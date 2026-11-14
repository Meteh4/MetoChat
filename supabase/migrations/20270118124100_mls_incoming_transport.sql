-- Production incoming OpenMLS transport (P03-031).
--
-- Realtime only signals that a conversation changed; the authenticated message row is the
-- delivery/sync contract. `mls_transport` is a Base64url MlsTransportEnvelope. It contains the
-- opaque GroupId, sender device id, client id, conversation id, and serialized MLS protocol
-- message. The application never treats it as legacy `ciphertext`.
--
-- This migration adds the receive contract only. The send/outbox rollout owns the producer RPC
-- and is deliberately separate: a future service-side relay or MLS producer can populate this
-- opaque column, while ordinary message RPCs continue to return the appended view field.

alter table public.messages add column mls_transport text;

comment on column public.messages.mls_transport is
    'Base64url MlsTransportEnvelope containing an opaque serialized OpenMLS application message and authenticated routing context; never plaintext.';

alter table public.messages add constraint messages_mls_transport_size check (
    mls_transport is null or char_length(mls_transport) between 1 and 1400000
);

-- A serialized MLS row does not also carry the legacy Signal-style ciphertext tuple. Keeping the
-- alternatives exclusive prevents a caller from silently choosing the wrong receive path after a
-- partial server write.
alter table public.messages drop constraint if exists e2ee_content_exclusivity;

alter table public.messages add constraint e2ee_content_exclusivity check (
    case
        -- Deletion is a tombstone: the original encrypted tuple is cleared, but the historical
        -- is_encrypted flag is retained for clients that use it to render the row transition.
        when deleted_at is not null then
            body is null
            and ciphertext is null
            and nonce is null
            and sender_key_id is null
            and mls_transport is null
        when is_encrypted then
            body is null
            and (
                (
                    mls_transport is null
                    and ciphertext is not null and ciphertext <> ''
                    and nonce is not null and nonce <> ''
                    and sender_key_id is not null and sender_key_id <> ''
                )
                or (
                    mls_transport is not null
                    and ciphertext is null and nonce is null and sender_key_id is null
                    and signature is null and group_epoch is null
                )
            )
        else
            ciphertext is null and nonce is null and sender_key_id is null and mls_transport is null
    end
);

-- `message_details` is the row returned by get_messages, get_message_changes, search, stars and
-- action responses. Append the field; existing view columns and all RPC signatures stay stable.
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
    m.is_encrypted,
    m.ciphertext,
    m.nonce,
    m.sender_key_id,
    m.signature,
    m.group_epoch,
    m.mls_transport
from public.messages m;

comment on column public.message_details.mls_transport is
    'Opaque Base64url MlsTransportEnvelope for the staged OpenMLS receive path.';

-- The MLS column is added after the universal write guard migration. Replace both trigger
-- functions here, after the column exists, so a fresh migration chain never references a future
-- column while still protecting opaque MLS rows from later SECURITY DEFINER writers.
create or replace function public.enforce_group_message_encryption()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    select c.kind, c.group_e2ee_enabled into conversation_kind, encryption_enabled
    from public.conversations c where c.id = new.conversation_id for no key update;
    -- MLS transport is a group-only alternative to the legacy signed-ciphertext tuple.
    if new.mls_transport is not null and (
        new.kind = 'system'
        or conversation_kind is distinct from 'group'
        or not encryption_enabled
    ) then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;
    if conversation_kind = 'group' and encryption_enabled and new.kind <> 'system' and (
        (
            new.mls_transport is null
            and (not new.is_encrypted or new.signature is null or new.group_epoch is null)
        )
        or (
            new.mls_transport is not null
            and (
                not new.is_encrypted
                or new.ciphertext is not null or new.nonce is not null or new.sender_key_id is not null
                or new.signature is not null or new.group_epoch is not null
            )
        )
        or new.body is not null
        or new.latitude is not null or new.longitude is not null or new.location_label is not null
        or new.link_preview is not null
    ) then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    if new.group_epoch is not null and conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    return new;
end;
$$;


revoke execute on function public.enforce_group_message_encryption() from public, anon, authenticated;
create or replace function public.enforce_message_security_on_update()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    -- No UPDATE may move a plaintext direct/disabled-group row into an enabled group, relabel
    -- a user row as a system event, or cosmetically change its confidentiality classification.
    -- Existing plaintext cannot become private retroactively; existing ciphertext cannot be
    -- downgraded. Every legitimate RPC edits content in place or deletes it without changing
    -- the sender, conversation, client id, message kind, or encryption marker.
    if new.conversation_id is distinct from old.conversation_id
        or new.sender_id is distinct from old.sender_id
        or new.client_id is distinct from old.client_id
        or new.kind is distinct from old.kind
        or new.is_encrypted is distinct from old.is_encrypted
        or (old.deleted_at is not null and new.deleted_at is null)
    then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;

    -- MLS edits are not a server operation yet; metadata updates may pass, but an opaque
    -- envelope cannot be replaced by legacy ciphertext or another envelope through UPDATE.
    if old.is_encrypted then
        if old.mls_transport is not null and new.deleted_at is null and (
            new.mls_transport is distinct from old.mls_transport
            or new.ciphertext is not null or new.nonce is not null or new.sender_key_id is not null
            or new.signature is not null or new.group_epoch is not null
        ) then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        if (old.group_epoch is not null and (new.group_epoch is null or new.signature is null))
            or (old.group_epoch is null and (new.group_epoch is not null or new.signature is not null))
            or (new.deleted_at is null and (
                (new.body is distinct from old.body and new.body is not null)
                or (new.latitude is distinct from old.latitude and new.latitude is not null)
                or (new.longitude is distinct from old.longitude and new.longitude is not null)
                or (new.location_label is distinct from old.location_label and new.location_label is not null)
                or (new.reply_to_id is distinct from old.reply_to_id and new.reply_to_id is not null)
                or (new.link_preview is distinct from old.link_preview and new.link_preview is not null)
                or (new.mls_transport is distinct from old.mls_transport and new.mls_transport is not null)
            ))
        then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        -- A deletion must erase content, not merely set the tombstone marker. The existing CHECK
        -- constraint enforces this too, but the guard keeps the rule explicit across RPC changes.
        if new.deleted_at is not null and (
            new.body is not null or new.ciphertext is not null or new.nonce is not null
            or new.sender_key_id is not null or new.latitude is not null or new.longitude is not null
            or new.location_label is not null or new.link_preview is not null
            or new.mls_transport is not null
        ) then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        -- Before rollout, an encrypted group row could exist without group authentication.
        -- Do not let a new edit of that old unsigned ciphertext bypass the enabled-group rule.
        -- Metadata refresh and deletion of such a row do not introduce new content.
        if old.group_epoch is null and new.deleted_at is null and (
            new.ciphertext is distinct from old.ciphertext
            or new.nonce is distinct from old.nonce
            or new.sender_key_id is distinct from old.sender_key_id
        ) then
            select c.kind into conversation_kind
            from public.conversations c where c.id = old.conversation_id;
            if conversation_kind = 'group' then
                select c.group_e2ee_enabled into encryption_enabled
                from public.conversations c where c.id = old.conversation_id for share nowait;
                if encryption_enabled then
                    raise exception 'group_encryption_required' using errcode = 'EG013';
                end if;
            end if;
        end if;
        return new;
    end if;

    -- Erasure needs no group flag: deletion cannot introduce content and must remain possible
    -- even during a send. The same content-clearing rule applies to every plaintext tombstone.
    if new.deleted_at is not null then
        if new.body is not null or new.ciphertext is not null or new.nonce is not null
            or new.sender_key_id is not null or new.latitude is not null or new.longitude is not null
            or new.location_label is not null or new.link_preview is not null
            or new.mls_transport is not null
            or new.reply_to_id is not null
        then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
        return new;
    end if;
    if old.kind = 'system' then
        return new;
    end if;

    -- Metadata refresh and content erasure add no plaintext. Avoid a conversation lock for
    -- those UPDATEs: a send may hold that row while waiting on a reply FK to this message,
    -- which an edit RPC already locked with FOR UPDATE. A second lock here could deadlock.
    if not (
        (new.body is distinct from old.body and new.body is not null)
        or (new.latitude is distinct from old.latitude and new.latitude is not null)
        or (new.longitude is distinct from old.longitude and new.longitude is not null)
        or (new.location_label is distinct from old.location_label and new.location_label is not null)
        or (new.reply_to_id is distinct from old.reply_to_id and new.reply_to_id is not null)
        or (new.link_preview is distinct from old.link_preview and new.link_preview is not null)
        or (new.link_preview_suppressed is distinct from old.link_preview_suppressed
            and not new.link_preview_suppressed)
    ) then
        return new;
    end if;

    -- Only a new/changed plaintext value in a group needs the rollout decision. A fast failure
    -- on lock contention is fail-closed and breaks the opposite lock order (message first in
    -- edit_message, conversation first in send_message's INSERT guard). The caller can retry.
    select c.kind into conversation_kind
    from public.conversations c where c.id = old.conversation_id;
    if conversation_kind is distinct from 'group' then
        return new;
    end if;
    select c.group_e2ee_enabled into encryption_enabled
    from public.conversations c where c.id = old.conversation_id for share nowait;
    if encryption_enabled then
        raise exception 'group_encryption_required' using errcode = 'EG013';
    end if;
    return new;
end;
$$;


revoke execute on function public.enforce_message_security_on_update() from public, anon, authenticated;

comment on function public.enforce_group_message_encryption() is
    'Locks group inserts against rollout, refuses mixed plaintext, and admits only the opaque MLS alternative or signed legacy ciphertext.';
comment on function public.enforce_message_security_on_update() is
    'Prevents ciphertext/MLS transport downgrades and new plaintext edits in enabled groups while allowing erasure and metadata updates.';

notify pgrst, 'reload schema';
