-- P03-044 — exact server confirmation for one canonical MLS send attempt.
--
-- The commit RPC returns the canonical ledger row, but a lost response needs a read-only query.
-- Confirmation is not keyed by client ID alone: the authenticated sender, conversation, canonical
-- GroupId, epoch, opaque transport, and message digest must all match the stored row. An unknown ID
-- returns no row; an already-used ID with different fields returns the P03-043 EM027 conflict.

create or replace function public.confirm_mls_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_mls_transport text,
    p_mls_group_id text,
    p_mls_epoch bigint,
    p_mls_message_digest text
)
returns setof public.mls_messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
    saved public.mls_messages;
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

    -- Do not turn this confirmation endpoint into a client-ID existence oracle for a non-member.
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

    -- P03-044's confirmation boundary is deliberately narrower than the canonical client key.
    -- The sender is included so one account cannot confirm another sender's row, and every opaque
    -- binding is compared before a row is returned. A mismatch is a known identity conflict, not a
    -- successful confirmation; an unknown client ID remains an empty result for P03-045 to classify.
    select *
      into saved
      from public.mls_messages m
     where m.conversation_id = p_conversation_id
       and m.sender_id = me
       and m.client_id = p_client_id
     for share;
    if not found then
        return;
    end if;

    if saved.group_id is distinct from p_mls_group_id
       or saved.epoch is distinct from p_mls_epoch
       or saved.mls_transport is distinct from p_mls_transport
       or saved.mls_message_digest is distinct from p_mls_message_digest
    then
        raise exception 'mls_message_conflict' using errcode = 'EM027';
    end if;

    return next saved;
    return;
end;
$$;

comment on function public.confirm_mls_message(uuid, uuid, text, text, bigint, text) is
    'Returns one MLS ledger row only when sender, conversation, client ID, GroupId, epoch, transport, and digest all match; unknown IDs return no row and mismatches fail with EM027.';
revoke all on function public.confirm_mls_message(uuid, uuid, text, text, bigint, text) from public, anon;
grant execute on function public.confirm_mls_message(uuid, uuid, text, text, bigint, text) to authenticated;

notify pgrst, 'reload schema';
