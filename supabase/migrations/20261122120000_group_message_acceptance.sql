-- Group message acceptance (ADR 0057). This still does NOT turn group E2EE on: every group keeps
-- `group_e2ee_enabled = false` until the client rollout is complete, and only then is the flag
-- flipped for a group (or all groups) in a server-side migration.
--
-- What this migration guarantees once a group is enabled:
--   * a plaintext `send_message` row in that group is refused (EG013);
--   * an unsigned/epoch-less row in that group is refused, including through the direct
--     `send_encrypted_message` path;
--   * `send_group_encrypted_message` locks the conversation row, requires the caller's complete key
--     batch for the current epoch, and refuses a stale epoch (EG011) or a missing batch (EG016).
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EG013 group_encryption_required, EG014 group_encryption_unavailable,
--   EG015 invalid_group_message, EG016 group_key_not_published.
--
-- `message_details` is left unchanged on purpose: group ciphertext rows already appear there but
-- without the signature/epoch, so previews keep showing the generic "Encrypted message" wording.
-- A later migration may append those columns; appending is required because `create or replace
-- view` cannot reorder or remove columns.

alter table public.messages
    add column signature text,
    add column group_epoch integer,
    add constraint messages_group_authentication_pair check ((group_epoch is null) = (signature is null)),
    add constraint messages_group_authentication_encrypted check (group_epoch is null or is_encrypted),
    add constraint messages_signature_length check (signature is null or char_length(signature) between 1 and 2048),
    add constraint messages_group_epoch_positive check (group_epoch is null or group_epoch > 0);

comment on column public.messages.signature is
    'Independent ECDSA signature over a group ciphertext (ADR 0057); null for direct/plaintext rows.';
comment on column public.messages.group_epoch is
    'Membership epoch the group key belonged to; null for direct/plaintext rows.';

-- Server-controlled rollout switch. No policy or grant lets a client write it.
alter table public.conversations
    add column group_e2ee_enabled boolean not null default false;

comment on column public.conversations.group_e2ee_enabled is
    'When true, this group accepts only signed, epoch-bound ciphertext (ADR 0057).';

-- Defence in depth: the RPCs are the only writers of `messages` (RLS has no insert policy), but a
-- future function must not be able to store a plaintext or unsigned row in an enabled group.
create function public.enforce_group_message_encryption()
returns trigger language plpgsql security definer set search_path = '' as $$
declare
    conversation_kind public.conversation_kind;
    encryption_enabled boolean;
begin
    select c.kind, c.group_e2ee_enabled into conversation_kind, encryption_enabled
    from public.conversations c where c.id = new.conversation_id;
    if conversation_kind = 'group' and encryption_enabled and (
        not new.is_encrypted or new.signature is null or new.group_epoch is null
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

create trigger messages_group_encryption_guard
before insert on public.messages
for each row execute function public.enforce_group_message_encryption();

-- Stores a signed group ciphertext for the current membership epoch.
create function public.send_group_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
    p_signature text,
    p_epoch integer,
    p_kind public.message_kind default 'text'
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
    current_epoch integer;
    member_count integer;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EG401';
    end if;
    if p_client_id is null
        or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = ''
        or p_sender_key_id is null or p_sender_key_id = ''
        or p_signature is null or p_signature = ''
        or p_epoch is null or p_epoch <= 0
        or p_kind is null or p_kind = 'system'
    then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256
        or char_length(p_sender_key_id) > 256 or char_length(p_signature) > 2048
    then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if not exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    -- Serialize with membership and device-key rotation: the epoch cannot change under this write.
    select c.kind, c.group_e2ee_enabled, c.group_sender_key_version
    into conversation_kind, encryption_enabled, current_epoch
    from public.conversations c
    where c.id = p_conversation_id
    for update;

    if conversation_kind is distinct from 'group' then
        raise exception 'invalid_group_message' using errcode = 'EG015';
    end if;
    if not encryption_enabled then
        raise exception 'group_encryption_unavailable' using errcode = 'EG014';
    end if;

    -- A retry is idempotent per (sender, client id), exactly like `send_message`: a device that
    -- lost the answer — or restarted and re-sealed the same draft — gets the row that already
    -- exists, even if the epoch rotated meanwhile. Comparing payloads would turn a lost response
    -- into a permanently failed message, because re-sealing never reproduces a ciphertext.
    select m.* into saved
    from public.messages m
    where m.sender_id = me and m.client_id = p_client_id;
    if saved.id is not null then
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_group_message' using errcode = 'EG015';
        end if;
        return saved;
    end if;

    if p_epoch <> current_epoch then
        raise exception 'stale_group_epoch' using errcode = 'EG011';
    end if;

    -- The sender must have published exactly one delivery per current member for this epoch.
    select count(*) into member_count
    from public.conversation_participants cp where cp.conversation_id = p_conversation_id;
    if member_count = 0 or member_count <> (
        select count(*) from public.group_key_deliveries d
        where d.group_id = p_conversation_id and d.epoch = p_epoch and d.sender_id = me
    ) then
        raise exception 'group_key_not_published' using errcode = 'EG016';
    end if;
    if exists (
        select 1 from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id and not exists (
            select 1 from public.group_key_deliveries d
            where d.group_id = p_conversation_id and d.epoch = p_epoch
              and d.sender_id = me and d.recipient_id = cp.user_id
        )
    ) or exists (
        select 1 from public.group_key_deliveries d
        where d.group_id = p_conversation_id and d.epoch = p_epoch and d.sender_id = me
          and not exists (
              select 1 from public.conversation_participants cp
              where cp.conversation_id = p_conversation_id and cp.user_id = d.recipient_id
          )
    ) then
        raise exception 'group_key_not_published' using errcode = 'EG016';
    end if;

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id,
        signature, group_epoch, is_encrypted
    )
    values (
        p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id,
        p_signature, p_epoch, true
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        -- Two devices of this account sent the same client id at once: the stored row is the answer.
        select m.* into saved
        from public.messages m
        where m.sender_id = me and m.client_id = p_client_id;
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_group_message' using errcode = 'EG015';
        end if;
    end if;

    return saved;
end;
$$;

revoke execute on function public.send_group_encrypted_message(uuid, uuid, text, text, text, text, integer, public.message_kind)
    from public, anon;
grant execute on function public.send_group_encrypted_message(uuid, uuid, text, text, text, text, integer, public.message_kind)
    to authenticated;

notify pgrst, 'reload schema';
