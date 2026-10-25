-- Copyright MetoChat contributors.
-- End-to-end encrypted messaging (ADR 0048, Signal-style Double Ratchet).
--
-- Dual-write migration: legacy `send_message` / plaintext `body` keep working for
-- existing conversations. New E2EE conversations store `body = NULL` and content
-- in `ciphertext` / `nonce`, keyed by `sender_key_id`.
--
-- RLS is unchanged: server / Supabase / Storage / Edge Functions still cannot read
-- message content. Metadata (who, when, membership, unread counts) remains visible.
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EE001 encryption_failed   EE002 decryption_failed   EE003 key_untrusted
--   EE004 key_missing         EE005 session_missing

-- ---------------------------------------------------------------------------------------------
-- 1. Device keys (transport only; public parts readable by conversation participants)
// ---------------------------------------------------------------------------------------------

create table public.device_keys (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    public_key bytea not null,
    fingerprint text not null,
    created_at timestamptz not null default now(),
    unique (user_id, device_id)
);

alter table public.device_keys enable row level security;

create policy "Device key owner can read and write own keys"
    on public.device_keys for all
    to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

create policy "Conversation participants can read peer device keys"
    on public.device_keys for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants cp
        join public.messages m on m.conversation_id = cp.conversation_id
        where cp.user_id = auth.uid()
          and m.sender_id = device_keys.user_id
    ));

-- ---------------------------------------------------------------------------------------------
-- 2. Encrypted message columns on public.messages
-- ---------------------------------------------------------------------------------------------

alter table public.messages add column ciphertext bytea;
alter table public.messages add column nonce bytea;
alter table public.messages add column sender_key_id uuid references public.device_keys (id);
alter table public.messages add column is_encrypted boolean not null default false;

-- A message is either legacy plaintext (body set, is_encrypted false) or E2EE
-- (ciphertext/nonce set, body null, is_encrypted true).
alter table public.messages add constraint e2ee_content_exclusivity
    check ((body is null) = is_encrypted);

comment on column public.messages.ciphertext is
    'Double-ratchet ciphertext. Set only for E2EE conversations; read by participants.';
comment on column public.messages.nonce is
    'Symmetric nonce used to seal the ciphertext. Set only for E2EE conversations.';
comment on column public.messages.sender_key_id is
    'Sender device key used to establish the session. Set only for E2EE conversations.';
comment on column public.messages.is_encrypted is
    'True when this row carries E2EE ciphertext instead of legacy plaintext body.';

-- ---------------------------------------------------------------------------------------------
-- 3. RPCs (security invoker; RLS still guards access, never content)
-- ---------------------------------------------------------------------------------------------

-- Stores an E2EE message from the current user and returns it. Idempotent per
-- (sender_id, client_id): retrying after a lost response never duplicates, and the
-- same client_id must reuse the same ciphertext/nonce on retry.
create function public.send_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext bytea,
    p_nonce bytea,
    p_key_id uuid
)
returns public.messages
language plpgsql
security definer
set search_path = ''
as $$
declare
    me uuid := auth.uid();
    saved public.messages;
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_client_id is null or p_ciphertext is null or p_nonce is null or p_key_id is null then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    if not exists (
        select 1
        from public.conversation_participants cp
        where cp.conversation_id = p_conversation_id
          and cp.user_id = me
    ) then
        raise exception 'conversation_not_found' using errcode = 'EE007';
    end if;

    insert into public.messages (conversation_id, sender_id, client_id, ciphertext, nonce, sender_key_id, is_encrypted)
    values (p_conversation_id, me, p_client_id, p_ciphertext, p_nonce, p_key_id, true)
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved
        from public.messages m
        where m.sender_id = me
          and m.client_id = p_client_id;

        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
    end if;

    return saved;
end;
$$;

-- One page of E2EE messages, newest first. Returns ciphertext; client decrypts locally.
create function public.get_encrypted_messages(
    p_conversation_id uuid,
    p_before_created_at timestamptz default null,
    p_before_id uuid default null,
    p_limit integer default 50
)
returns setof public.messages
language sql
stable
security invoker
set search_path = ''
as $$
    select m.*
    from public.messages m
    where m.conversation_id = p_conversation_id
      and m.is_encrypted
      and (
          p_before_created_at is null
          or (m.created_at, m.id) < (p_before_created_at, coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid))
      )
    order by m.created_at desc, m.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- RPCs are for signed-in users only.
revoke execute on function public.send_encrypted_message(uuid, uuid, bytea, bytea, uuid) from public, anon;
revoke execute on function public.get_encrypted_messages(uuid, timestamptz, uuid, integer) from public, anon;
grant execute on function public.send_encrypted_message(uuid, uuid, bytea, bytea, uuid) to authenticated;
grant execute on function public.get_encrypted_messages(uuid, timestamptz, uuid, integer) to authenticated;

-- Realtime authorization: ciphertext broadcast on private channels (unchanged pattern).
create policy "Participants can receive encrypted conversation broadcasts"
    on realtime.messages for select
    to authenticated
    using (
        realtime.messages.extension = 'broadcast'
        and public.is_conversation_participant(public.conversation_topic_id((select realtime.topic())))
    );

create policy "Participants can send encrypted conversation broadcasts"
    on realtime.messages for insert
    to authenticated
    with check (
        realtime.messages.extension = 'broadcast'
        and public.is_conversation_participant(public.conversation_topic_id((select realtime.topic())))
    );
