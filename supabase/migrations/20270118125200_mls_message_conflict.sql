-- P03-043 — explicit refusal for conflicting payloads under a used MLS client ID.
--
-- P03-042 returns an exact retry, but a valid envelope carrying a different message, digest,
-- GroupId, epoch, or sender for that conversation/client identity is not a new delivery. Return a
-- stable MLS conflict code rather than allowing a re-encryption to become another canonical row.

create or replace function public.commit_mls_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_mls_transport text,
    p_mls_group_id text,
    p_mls_epoch bigint,
    p_mls_message_digest text
)
returns public.mls_messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    current_group_id text;
    canonical_group_id text;
    current_epoch bigint;
    saved public.mls_messages;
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
    if p_conversation_id is null
        or p_client_id is null
        or p_mls_transport is null
        or p_mls_transport = ''
        or p_mls_group_id is null
        or p_mls_group_id = ''
        or p_mls_epoch is null
        or p_mls_epoch < 0
        or p_mls_message_digest is null
        or p_mls_message_digest = ''
        or char_length(p_mls_transport) > 1400000
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;
    if p_mls_transport !~ '^[A-Za-z0-9_-]+$'
        or char_length(p_mls_group_id) not between 2 and 340
        or p_mls_group_id !~ '^[A-Za-z0-9_-]+$'
        or p_mls_message_digest !~ '^[A-Za-z0-9_-]{43}$'
    then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- Membership is checked before parsing the opaque payload. A caller cannot use this RPC to
    -- probe transport/suite details for a conversation it does not participate in.
    select c.kind, c.group_e2ee_enabled
      into conversation_kind, encryption_enabled
      from public.conversations c
      join public.conversation_participants cp on cp.conversation_id = c.id
     where c.id = p_conversation_id
       and cp.user_id = me
     for update of c;
    if not found then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if conversation_kind is distinct from 'group' or not encryption_enabled then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- The opaque GroupId is bound to this conversation's server directory row. The group state
    -- itself remains client-owned; this check only prevents a caller from moving an envelope
    -- between conversations or inventing a second GroupId for the same conversation. The older
    -- group-directory RPC stores standard padded Base64, while the message transport contract uses
    -- canonical unpadded Base64url; normalize only that representation boundary.
    select g.group_id
      into current_group_id
      from public.mls_conversation_groups g
     where g.conversation_id = p_conversation_id
     for update;
    canonical_group_id := rtrim(
        replace(replace(replace(current_group_id, '+', '-'), '/', '_'), E'\n', ''),
        '='
    );
    if current_group_id is null or canonical_group_id <> p_mls_group_id then
        raise exception 'invalid_mls_message' using errcode = 'EM015';
    end if;

    -- Decode and validate the version-2 MTCM projection. The two-byte suite field is the selected
    -- MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519 suite (0x0001); every other suite/version is
    -- rejected rather than reinterpreted. The application message remains opaque.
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
        envelope_conversation := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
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
        envelope_sender_device := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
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
        envelope_client_id := convert_from(
            substring(transport_bytes from transport_offset for field_length::integer),
            'UTF8'
        );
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

    -- P03-042: check an existing canonical row before the current-epoch gate. An exact retry
    -- remains a confirmation even after a later membership commit advances the group cursor;
    -- a different same-ID payload is an explicit EM027 conflict.
    select *
      into saved
      from public.mls_messages m
     where m.conversation_id = p_conversation_id
       and m.client_id = p_client_id
     for update;
    if found then
        if saved.sender_id is distinct from me
           or saved.group_id is distinct from p_mls_group_id
           or saved.epoch is distinct from p_mls_epoch
           or saved.mls_transport is distinct from p_mls_transport
           or saved.mls_message_digest is distinct from p_mls_message_digest
        then
            raise exception 'mls_message_conflict' using errcode = 'EM027';
        end if;
        return saved;
    end if;

    -- Membership commits are the server's epoch cursor. Epoch zero is the initial group state;
    -- after a commit is accepted, an application message must name the latest committed epoch.
    -- The GroupId row lock above serializes this read with the group-commit writer.
    select coalesce(max(e.epoch), 0)
      into current_epoch
      from public.mls_group_commit_events e
     where e.conversation_id = p_conversation_id
       and e.group_id = current_group_id;
    if p_mls_epoch <> current_epoch then
        raise exception 'mls_epoch_conflict' using errcode = 'EM020';
    end if;

    insert into public.mls_messages (
        conversation_id,
        sender_id,
        group_id,
        epoch,
        client_id,
        mls_transport,
        mls_message_digest
    ) values (
        p_conversation_id,
        me,
        p_mls_group_id,
        p_mls_epoch,
        p_client_id,
        p_mls_transport,
        p_mls_message_digest
    )
    on conflict on constraint mls_messages_conversation_client_key do nothing
    returning * into saved;

    if not found then
        select *
          into saved
          from public.mls_messages m
         where m.conversation_id = p_conversation_id
           and m.client_id = p_client_id
         for update;
        if not found
           or saved.sender_id is distinct from me
           or saved.group_id is distinct from p_mls_group_id
           or saved.epoch is distinct from p_mls_epoch
           or saved.mls_transport is distinct from p_mls_transport
           or saved.mls_message_digest is distinct from p_mls_message_digest
        then
            -- A concurrent insert can win the canonical client-ID constraint between the initial
            -- lookup and this insert. Re-read it and return the same typed conflict refusal rather
            -- than treating the losing request as accepted.
            raise exception 'mls_message_conflict' using errcode = 'EM027';
        end if;
    end if;

    return saved;
end;
$$;

comment on function public.commit_mls_message(uuid, uuid, text, text, bigint, text) is
    'Validates participant membership, the selected MLS v2 suite, envelope bindings, and the exact client ID; exact retries return the original row and conflicting payloads fail with EM027.';
revoke all on function public.commit_mls_message(uuid, uuid, text, text, bigint, text) from public, anon;
grant execute on function public.commit_mls_message(uuid, uuid, text, text, bigint, text) to authenticated;

notify pgrst, 'reload schema';
