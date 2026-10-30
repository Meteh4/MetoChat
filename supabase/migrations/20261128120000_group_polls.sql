-- Encrypted polls in groups (ADR 0057).
--
-- A group poll is a poll message sealed like any other group message, so its question and its
-- options are already ciphertext. What is still plaintext is the *ballot*: the row that says who
-- voted, and which options they picked, lives outside the message.
--
-- A ballot is therefore sealed with the voter's own group sender key for the poll's epoch, and
-- signed with the same signing key that authenticates their messages. Every member can open it —
-- they hold the voter's epoch key — and nobody else can: the key travels only in the per-member
-- envelopes. Counting happens on the device (`tallyEncryptedPoll`), so the server stores an opaque
-- blob and the voter's identity, exactly as it already does for a direct chat.
--
-- The direct path is untouched: a direct ballot keeps both new columns null and every existing
-- constraint still applies to it.

alter table public.encrypted_poll_ballots
    add column signature text,
    add column group_epoch integer,
    add constraint encrypted_poll_ballots_group_authentication_pair
        check ((group_epoch is null) = (signature is null)),
    add constraint encrypted_poll_ballots_signature_length
        check (signature is null or char_length(signature) between 1 and 2048),
    add constraint encrypted_poll_ballots_group_epoch_positive
        check (group_epoch is null or group_epoch > 0);

comment on column public.encrypted_poll_ballots.signature is
    'Independent group signature over the ballot ciphertext (ADR 0057); null for a direct ballot.';
comment on column public.encrypted_poll_ballots.group_epoch is
    'The membership epoch of the voter''s group key; null for a direct ballot.';

drop function public.set_encrypted_poll_ballot(uuid, text, text, text);

create function public.set_encrypted_poll_ballot(
    p_message_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
    p_signature text default null,
    p_epoch integer default null
) returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    target public.messages := public.lock_message_of_participant(p_message_id);
    me uuid := auth.uid();
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    current_epoch integer;
begin
    if target.deleted_at is not null or not target.is_encrypted or target.kind <> 'poll'
        or p_ciphertext is null or char_length(p_ciphertext) not between 1 and 65536
        or p_nonce is null or char_length(p_nonce) not between 1 and 256
        or p_sender_key_id is null or char_length(p_sender_key_id) not between 1 and 256 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    -- Serialized with a membership or rollout change: the epoch cannot move under this ballot.
    select c.kind, c.group_e2ee_enabled, c.group_sender_key_version
    into conversation_kind, encryption_enabled, current_epoch
    from public.conversations c
    where c.id = target.conversation_id
    for update;

    if conversation_kind = 'direct' then
        if p_signature is not null or p_epoch is not null then
            raise exception 'invalid_message' using errcode = 'MC008';
        end if;
    elsif conversation_kind = 'group' then
        -- No plaintext ballot in an encrypted group: a signed, current-epoch ballot or nothing.
        if not encryption_enabled then
            raise exception 'group_encryption_unavailable' using errcode = 'EG014';
        end if;
        if p_signature is null or char_length(p_signature) not between 1 and 2048
            or p_epoch is null or p_epoch <= 0 then
            raise exception 'invalid_group_message' using errcode = 'EG015';
        end if;
        if p_epoch <> current_epoch then
            raise exception 'stale_group_epoch' using errcode = 'EG011';
        end if;
    else
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;

    insert into public.encrypted_poll_ballots(
        message_id, voter_id, ciphertext, nonce, sender_key_id, signature, group_epoch
    )
    values (target.id, me, p_ciphertext, p_nonce, p_sender_key_id, p_signature, p_epoch)
    on conflict (message_id, voter_id) do update
    set ciphertext = excluded.ciphertext, nonce = excluded.nonce,
        sender_key_id = excluded.sender_key_id, signature = excluded.signature,
        group_epoch = excluded.group_epoch, updated_at = now();
    perform public.broadcast_signal('conversation:' || target.conversation_id, 'messages_changed',
        jsonb_build_object('conversation_id', target.conversation_id));
end;
$$;

revoke execute on function public.set_encrypted_poll_ballot(uuid, text, text, text, text, integer) from public, anon;
grant execute on function public.set_encrypted_poll_ballot(uuid, text, text, text, text, integer) to authenticated;

drop function public.get_encrypted_poll_ballots(uuid, uuid[]);

create function public.get_encrypted_poll_ballots(p_conversation_id uuid, p_message_ids uuid[])
returns table(
    message_id uuid,
    voter_id uuid,
    ciphertext text,
    nonce text,
    sender_key_id text,
    signature text,
    group_epoch integer
)
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    conversation_kind public.conversation_kind;
begin
    if me is null then raise exception 'not_authenticated' using errcode = 'MC401'; end if;
    if p_message_ids is null or cardinality(p_message_ids) > 100 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    select c.kind into conversation_kind
    from public.conversations c
    join public.conversation_participants cp on cp.conversation_id = c.id and cp.user_id = me
    where c.id = p_conversation_id;
    if conversation_kind is null then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    return query
    select b.message_id, b.voter_id, b.ciphertext, b.nonce, b.sender_key_id, b.signature, b.group_epoch
    from public.encrypted_poll_ballots b
    join public.messages m on m.id = b.message_id
    join public.conversation_participants cp on cp.conversation_id = m.conversation_id and cp.user_id = me
    join public.conversation_participants voter on voter.conversation_id = m.conversation_id and voter.user_id = b.voter_id
    where m.conversation_id = p_conversation_id and m.id = any(p_message_ids)
      and m.kind = 'poll' and m.is_encrypted and m.deleted_at is null
      and (cp.cleared_at is null or m.created_at > cp.cleared_at)
      and not exists (select 1 from public.message_hidden h where h.message_id = m.id and h.user_id = me);
end;
$$;

revoke execute on function public.get_encrypted_poll_ballots(uuid, uuid[]) from public, anon;
grant execute on function public.get_encrypted_poll_ballots(uuid, uuid[]) to authenticated;

notify pgrst, 'reload schema';
