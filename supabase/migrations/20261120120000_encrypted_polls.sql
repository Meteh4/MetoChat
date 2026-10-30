-- Encrypted direct-chat polls: the question, answers and ballots stay ciphertext.
-- The server sees the poll, voter identity and timing but not the selected options.
-- The latest encrypted ballot per participant replaces the preceding one.

create table public.encrypted_poll_ballots (
    message_id uuid not null references public.messages(id) on delete cascade,
    voter_id uuid not null references auth.users(id) on delete cascade,
    ciphertext text not null check (char_length(ciphertext) between 1 and 65536),
    nonce text not null check (char_length(nonce) between 1 and 256),
    sender_key_id text not null check (char_length(sender_key_id) between 1 and 256),
    updated_at timestamptz not null default now(),
    primary key (message_id, voter_id)
);
alter table public.encrypted_poll_ballots enable row level security;
revoke all on public.encrypted_poll_ballots from public, anon, authenticated;

-- Keep the existing encrypted send contract, but allow polls in direct conversations only.
create or replace function public.send_encrypted_message(
    p_conversation_id uuid, p_client_id uuid, p_ciphertext text, p_nonce text,
    p_sender_key_id text, p_kind public.message_kind default 'text'
) returns public.messages
language plpgsql security definer set search_path = '' as $$
declare me uuid := auth.uid(); saved public.messages;
begin
    if me is null then raise exception 'not_authenticated' using errcode = 'EE401'; end if;
    if p_client_id is null or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = '' or p_sender_key_id is null or p_sender_key_id = ''
        or p_kind is null or p_kind = 'system'
        or char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256
        or char_length(p_sender_key_id) > 256 then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    if not exists (select 1 from public.conversation_participants cp
                   where cp.conversation_id = p_conversation_id and cp.user_id = me) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;
    if p_kind = 'poll' and not exists (select 1 from public.conversations c
                                      where c.id = p_conversation_id and c.kind = 'direct') then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    insert into public.messages (conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id, is_encrypted)
    values (p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id, true)
    on conflict on constraint messages_sender_client_key do nothing returning * into saved;
    if saved.id is null then
        select m.* into saved from public.messages m where m.sender_id = me and m.client_id = p_client_id;
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
    end if;
    return saved;
end;
$$;

create function public.set_encrypted_poll_ballot(
    p_message_id uuid, p_ciphertext text, p_nonce text, p_sender_key_id text
) returns void language plpgsql security definer set search_path = '' as $$
declare target public.messages := public.lock_message_of_participant(p_message_id); me uuid := auth.uid();
begin
    if target.deleted_at is not null or not target.is_encrypted or target.kind <> 'poll'
        or not exists (select 1 from public.conversations c where c.id = target.conversation_id and c.kind = 'direct')
        or p_ciphertext is null or char_length(p_ciphertext) not between 1 and 65536
        or p_nonce is null or char_length(p_nonce) not between 1 and 256
        or p_sender_key_id is null or char_length(p_sender_key_id) not between 1 and 256 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    insert into public.encrypted_poll_ballots(message_id, voter_id, ciphertext, nonce, sender_key_id)
    values (target.id, me, p_ciphertext, p_nonce, p_sender_key_id)
    on conflict (message_id, voter_id) do update
    set ciphertext = excluded.ciphertext, nonce = excluded.nonce,
        sender_key_id = excluded.sender_key_id, updated_at = now();
    perform public.broadcast_signal('conversation:' || target.conversation_id, 'messages_changed',
        jsonb_build_object('conversation_id', target.conversation_id));
end;
$$;
revoke execute on function public.set_encrypted_poll_ballot(uuid, text, text, text) from public, anon;
grant execute on function public.set_encrypted_poll_ballot(uuid, text, text, text) to authenticated;

create function public.get_encrypted_poll_ballots(p_conversation_id uuid, p_message_ids uuid[])
returns table(message_id uuid, voter_id uuid, ciphertext text, nonce text, sender_key_id text)
language plpgsql security definer set search_path = '' as $$
declare me uuid := auth.uid();
begin
    if me is null then raise exception 'not_authenticated' using errcode = 'MC401'; end if;
    if p_message_ids is null or cardinality(p_message_ids) > 100 then
        raise exception 'invalid_message' using errcode = 'MC008';
    end if;
    if not exists (select 1 from public.conversation_participants cp
                   join public.conversations c on c.id = cp.conversation_id
                   where cp.conversation_id = p_conversation_id and cp.user_id = me and c.kind = 'direct') then
        raise exception 'conversation_not_found' using errcode = 'MC007';
    end if;
    return query
    select b.message_id, b.voter_id, b.ciphertext, b.nonce, b.sender_key_id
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

-- Delete-for-everyone clears the question and ballots together, even though the message is a tombstone.
create function public.purge_deleted_encrypted_poll_ballots() returns trigger
language plpgsql security definer set search_path = '' as $$
begin
    if new.deleted_at is not null and old.deleted_at is null then
        delete from public.encrypted_poll_ballots where message_id = new.id;
    end if;
    return new;
end;
$$;
revoke execute on function public.purge_deleted_encrypted_poll_ballots() from public, anon, authenticated;
create trigger purge_deleted_encrypted_poll_ballots after update of deleted_at on public.messages
for each row execute function public.purge_deleted_encrypted_poll_ballots();
