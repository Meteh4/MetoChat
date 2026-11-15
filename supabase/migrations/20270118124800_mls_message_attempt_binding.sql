-- P03-037 — one canonical MLS send-attempt binding.
--
-- The opaque transport already carries the routing context used by MLS AAD. This migration makes
-- the confirmation boundary explicit as well: the request supplies the canonical GroupId, epoch,
-- and SHA-256 of the serialized MLS message, and the RPC parses the version-2 transport envelope
-- far enough to prove that those fields (including the client-message ID) are the same bytes that
-- are being stored. The server still never decrypts or interprets MLS protocol content.
--
-- Older rows written by the initial opaque-transport migration are retained as legacy-unbound rows
-- (all three new columns remain null). They cannot satisfy a new bound confirmation and are not
-- accepted as a retry for a new version-2 attempt.

alter table public.messages add column mls_group_id text;
alter table public.messages add column mls_epoch bigint;
alter table public.messages add column mls_message_digest text;

comment on column public.messages.mls_group_id is
    'Canonical unpadded Base64url MLS GroupId for a version-2 mls_transport send attempt.';
comment on column public.messages.mls_epoch is
    'Non-negative MLS epoch bound to the exact serialized application message in mls_transport.';
comment on column public.messages.mls_message_digest is
    'Canonical unpadded Base64url SHA-256 of the serialized MLS application message bytes.';

-- The middle branch preserves already stored opaque rows from 20270118124100 without allowing a
-- partially populated new binding. New RPC writes must satisfy the final branch.
alter table public.messages add constraint messages_mls_attempt_binding check (
    (mls_transport is null and mls_group_id is null and mls_epoch is null and mls_message_digest is null)
    or (
        mls_transport is not null
        and mls_group_id is null
        and mls_epoch is null
        and mls_message_digest is null
    )
    or (
        mls_transport is not null
        and mls_group_id ~ '^[A-Za-z0-9_-]{2,340}$'
        and mls_epoch is not null and mls_epoch >= 0
        and mls_message_digest ~ '^[A-Za-z0-9_-]{43}$'
    )
) not valid;

-- Binding fields are immutable for a live MLS row. The legacy unbound middle branch above is only
-- a compatibility shape for historical rows; it must not be bindable later or have its opaque
-- transport relabelled. Tombstone deletion is the one allowed transition and clears all fields.
create or replace function public.enforce_mls_attempt_binding_update()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
    if old.mls_transport is not null
        and old.deleted_at is null
        and new.deleted_at is null
        and (
            new.mls_transport is distinct from old.mls_transport
            or new.mls_group_id is distinct from old.mls_group_id
            or new.mls_epoch is distinct from old.mls_epoch
            or new.mls_message_digest is distinct from old.mls_message_digest
        )
    then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    return new;
end;
$$;

revoke execute on function public.enforce_mls_attempt_binding_update() from public, anon, authenticated;
drop trigger if exists enforce_mls_attempt_binding_update on public.messages;
create trigger enforce_mls_attempt_binding_update
before update of mls_transport, mls_group_id, mls_epoch, mls_message_digest on public.messages
for each row execute function public.enforce_mls_attempt_binding_update();

-- The old five-argument overload would accept an opaque row without an epoch/digest binding. Remove
-- it rather than leave a callable downgrade beside the new exact-attempt contract.
drop function if exists public.send_mls_message(uuid, uuid, text, public.message_kind, uuid);

create function public.send_mls_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_mls_transport text,
    p_mls_group_id text,
    p_mls_epoch bigint,
    p_mls_message_digest text,
    p_kind public.message_kind default 'text',
    p_reply_to_id uuid default null
)
returns public.messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.messages;
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    transport_bytes bytea;
    transport_offset integer;
    field_length bigint;
    envelope_conversation text;
    envelope_group_id bytea;
    envelope_sender_device text;
    envelope_client_id text;
    envelope_epoch_bytes bytea;
    envelope_message bytea;
    envelope_epoch bigint := 0;
    envelope_group_id_text text;
    envelope_message_digest text;
    canonical_transport text;
    byte_index integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EM401';
    end if;
    if p_client_id is null
        or p_mls_transport is null
        or p_mls_transport = ''
        or p_mls_group_id is null
        or p_mls_group_id = ''
        or p_mls_epoch is null
        or p_mls_message_digest is null
        or p_mls_message_digest = ''
        or p_kind is null
        or p_kind = 'system'
        or char_length(p_mls_transport) > 1400000
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;
    if p_mls_transport !~ '^[A-Za-z0-9_-]+$'
        or p_mls_group_id !~ '^[A-Za-z0-9_-]{2,340}$'
        or p_mls_epoch < 0
        or p_mls_message_digest !~ '^[A-Za-z0-9_-]{43}$'
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- Decode and validate the version-2 MTCM projection. This is routing/digest validation only;
    -- the serialized MLS message remains opaque to PostgreSQL and is never decrypted here.
    begin
        transport_bytes := decode(
            replace(replace(p_mls_transport, '-', '+'), '_', '/') ||
                repeat('=', (4 - (char_length(p_mls_transport) % 4)) % 4),
            'base64'
        );
        canonical_transport := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(transport_bytes, 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );
        if canonical_transport <> p_mls_transport then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        if octet_length(transport_bytes) < 7
            or octet_length(transport_bytes) > 1048576
            or substring(transport_bytes from 1 for 4) <> convert_to('MTCM', 'UTF8')
            or get_byte(transport_bytes, 4) <> 2
            or get_byte(transport_bytes, 5) <> 0
            or get_byte(transport_bytes, 6) <> 1
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;

        transport_offset := 8;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_conversation := convert_from(substring(transport_bytes from transport_offset for field_length::integer), 'UTF8');
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 255
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_group_id := substring(transport_bytes from transport_offset for field_length::integer);
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_sender_device := convert_from(substring(transport_bytes from transport_offset for field_length::integer), 'UTF8');
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1 or field_length > 128
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_client_id := convert_from(substring(transport_bytes from transport_offset for field_length::integer), 'UTF8');
        transport_offset := transport_offset + field_length;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length <> 8 or transport_offset + field_length - 1 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_epoch_bytes := substring(transport_bytes from transport_offset for 8);
        transport_offset := transport_offset + 8;
        for byte_index in 0..7 loop
            envelope_epoch := envelope_epoch * 256 + get_byte(envelope_epoch_bytes, byte_index);
        end loop;

        if transport_offset + 3 > octet_length(transport_bytes) then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        field_length := (get_byte(transport_bytes, transport_offset - 1)::bigint * 16777216)
            + (get_byte(transport_bytes, transport_offset)::bigint * 65536)
            + (get_byte(transport_bytes, transport_offset + 1)::bigint * 256)
            + get_byte(transport_bytes, transport_offset + 2)::bigint;
        transport_offset := transport_offset + 4;
        if field_length < 1
            or field_length > 1048576
            or transport_offset + field_length - 1 > octet_length(transport_bytes)
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        envelope_message := substring(transport_bytes from transport_offset for field_length::integer);
        transport_offset := transport_offset + field_length;

        if transport_offset <> octet_length(transport_bytes) + 1 then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;

        -- PostgreSQL's base64 encoder is the standard alphabet; the client contract is
        -- unpadded Base64url. Normalize both alphabet and line wrapping before comparing the
        -- explicit request fields, otherwise a GroupId containing '+' or '/' would be rejected.
        envelope_group_id_text := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(envelope_group_id, 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );
        envelope_message_digest := rtrim(
            replace(
                replace(
                    replace(
                        replace(encode(extensions.digest(envelope_message, 'sha256'), 'base64'), '+', '-'),
                        '/',
                        '_'
                    ),
                    E'\n',
                    ''
                ),
                E'\r',
                ''
            ),
            '='
        );

        if envelope_conversation <> p_conversation_id::text
            or envelope_client_id <> p_client_id::text
            or envelope_group_id_text <> p_mls_group_id
            or envelope_epoch <> p_mls_epoch
            or envelope_message_digest <> p_mls_message_digest
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
    exception when others then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end;

    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Serialize rollout and membership changes with this send. The MLS group itself remains
    -- client-owned; this lock only prevents a disabled/removed conversation from admitting a row.
    select c.kind, c.group_e2ee_enabled
    into conversation_kind, encryption_enabled
    from public.conversations c
    where c.id = p_conversation_id
    for update;

    if conversation_kind is distinct from 'group' or not encryption_enabled then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- A lost response is answered by the original row. Every binding field is compared, so an
    -- old row or a different ciphertext/GroupId/epoch cannot be mistaken for this attempt.
    select m.* into saved
    from public.messages m
    where m.sender_id = me
      and m.client_id = p_client_id;
    if saved.id is not null then
        if saved.conversation_id <> p_conversation_id
            or saved.kind is distinct from p_kind
            or saved.reply_to_id is distinct from p_reply_to_id
            or saved.is_encrypted is distinct from true
            or saved.mls_transport is distinct from p_mls_transport
            or saved.mls_group_id is distinct from p_mls_group_id
            or saved.mls_epoch is distinct from p_mls_epoch
            or saved.mls_message_digest is distinct from p_mls_message_digest
            or saved.body is not null
            or saved.ciphertext is not null
            or saved.nonce is not null
            or saved.sender_key_id is not null
            or saved.signature is not null
            or saved.group_epoch is not null
            or saved.deleted_at is not null
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
        return saved;
    end if;

    if p_reply_to_id is not null and not exists (
        select 1
        from public.messages quoted
        where quoted.id = p_reply_to_id
          and quoted.conversation_id = p_conversation_id
          and quoted.deleted_at is null
          and quoted.kind <> 'system'
    ) then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    insert into public.messages (
        conversation_id,
        sender_id,
        client_id,
        kind,
        is_encrypted,
        mls_transport,
        mls_group_id,
        mls_epoch,
        mls_message_digest,
        reply_to_id
    ) values (
        p_conversation_id,
        me,
        p_client_id,
        p_kind,
        true,
        p_mls_transport,
        p_mls_group_id,
        p_mls_epoch,
        p_mls_message_digest,
        p_reply_to_id
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved
        from public.messages m
        where m.sender_id = me
          and m.client_id = p_client_id;
        if saved.id is null
            or saved.conversation_id <> p_conversation_id
            or saved.kind is distinct from p_kind
            or saved.reply_to_id is distinct from p_reply_to_id
            or saved.is_encrypted is distinct from true
            or saved.mls_transport is distinct from p_mls_transport
            or saved.mls_group_id is distinct from p_mls_group_id
            or saved.mls_epoch is distinct from p_mls_epoch
            or saved.mls_message_digest is distinct from p_mls_message_digest
            or saved.body is not null
            or saved.ciphertext is not null
            or saved.nonce is not null
            or saved.sender_key_id is not null
            or saved.signature is not null
            or saved.group_epoch is not null
            or saved.deleted_at is not null
        then
            raise exception 'invalid_mls_message' using errcode = 'EM015';
        end if;
    end if;

    return saved;
end;
$$;

revoke execute on function public.send_mls_message(uuid, uuid, text, text, bigint, text, public.message_kind, uuid)
    from public, anon;
grant execute on function public.send_mls_message(uuid, uuid, text, text, bigint, text, public.message_kind, uuid)
    to authenticated;



-- The earlier delete RPC predates the MLS columns. Replace it so deleting an MLS row clears the
-- opaque transport and all attempt-binding metadata in the same tombstone update; otherwise the
-- MLS content-exclusivity guard would correctly reject the delete rather than leave content behind.
create or replace function public.delete_message_for_everyone(p_message_id uuid)
returns text[]
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    paths text[];
begin
    if target.kind = 'system' or target.sender_id <> auth.uid() then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;
    if target.deleted_at is not null then
        return '{}'::text[];
    end if;
    if target.created_at < now() - interval '48 hours' then
        raise exception 'message_action_not_allowed' using errcode = 'MC010';
    end if;

    select coalesce(array_agg(path), '{}'::text[]) into paths
    from (
        select a.storage_path as path from public.message_attachments a where a.message_id = target.id
        union
        select a.thumbnail_path from public.message_attachments a
        where a.message_id = target.id and a.thumbnail_path is not null
    ) files;

    delete from public.message_attachments where message_id = target.id;
    delete from public.message_reactions where message_id = target.id;
    update public.messages
    set body = null,
        -- The content of a sealed row is the ciphertext: a delete that kept it removed only the
        -- label, and any device holding the key could still open the "deleted" message.
        ciphertext = null,
        nonce = null,
        sender_key_id = null,
        latitude = null,
        longitude = null,
        location_label = null,
        link_preview = null,
        link_preview_suppressed = false,
        -- MLS attempt metadata is content-bound too; a tombstone cannot retain a
        -- transport or a binding that a later client could mistake for a live send.
        mls_transport = null,
        mls_group_id = null,
        mls_epoch = null,
        mls_message_digest = null,
        reply_to_id = null,
        edited_at = null,
        deleted_at = now(),
        updated_at = now()
    where id = target.id;

    update public.messages
    set updated_at = now()
    where reply_to_id = target.id;

    return paths;
end;
$$;

revoke execute on function public.delete_message_for_everyone(uuid) from public, anon;
grant execute on function public.delete_message_for_everyone(uuid) to authenticated;



-- The receive migration created the first opaque-transport view before the attempt-binding
-- columns existed. Replace it with the same column order plus the three explicit binding fields;
-- clients reading a page/change row must see the exact projection that send_mls_message returned.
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
    m.mls_transport,
    m.mls_group_id,
    m.mls_epoch,
    m.mls_message_digest
from public.messages m;

comment on column public.message_details.mls_transport is
    'Opaque Base64url MlsTransportEnvelope for the staged OpenMLS receive path.';

comment on column public.message_details.mls_group_id is
    'Canonical Base64url MLS GroupId bound to the exact mls_transport attempt.';

comment on column public.message_details.mls_epoch is
    'MLS epoch bound to the exact mls_transport attempt.';

comment on column public.message_details.mls_message_digest is
    'Canonical Base64url SHA-256 of the serialized MLS message in mls_transport.';


notify pgrst, 'reload schema';
