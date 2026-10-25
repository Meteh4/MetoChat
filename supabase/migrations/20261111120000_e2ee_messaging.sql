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
-- Encryption is orthogonal to `kind`: an encrypted message keeps the kind of its
-- content (`text` today, media kinds later) and is marked by `is_encrypted`. That is
-- why no `message_kind` enum value is added: an older client that does not know the
-- flag still renders the row as "unsupported content" instead of an unknown kind.
--
-- All ciphertext / nonce / key material is Base64 `text` on the wire and in storage,
-- matching `core:network` DTOs (the client never hex-encodes; `bytea` would make the
-- PostgREST encoding ambiguous).
--
-- New error codes (keep in sync with core/data/.../common/RemoteErrorCodes.kt):
--   EE001 encryption_failed   EE002 decryption_failed   EE003 key_untrusted
--   EE004 key_missing         EE005 session_missing

-- ---------------------------------------------------------------------------------------------
-- 1. Device keys (public halves only; private keys never leave the device)
-- ---------------------------------------------------------------------------------------------

create table public.device_keys (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles (id) on delete cascade,
    device_id text not null,
    -- Base64 public identity key. The matching private key lives in the device keystore.
    public_key text not null,
    fingerprint text not null,
    created_at timestamptz not null default now(),
    unique (user_id, device_id),
    constraint device_keys_public_key_not_blank check (public_key <> ''),
    constraint device_keys_fingerprint_not_blank check (fingerprint <> '')
);

alter table public.device_keys enable row level security;

create policy "Device key owner can read and write own keys"
    on public.device_keys for all
    to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

-- Public keys of people the caller already shares a conversation with. Deliberately NOT
-- derived from `messages`: a brand-new conversation has no message yet, and the sender
-- needs the peer's key to establish the session before the first message exists.
create policy "Conversation participants can read peer device keys"
    on public.device_keys for select
    to authenticated
    using (exists (
        select 1
        from public.conversation_participants me
        join public.conversation_participants peer
          on peer.conversation_id = me.conversation_id
        where me.user_id = auth.uid()
          and peer.user_id = device_keys.user_id
    ));

-- ---------------------------------------------------------------------------------------------
-- 2. Encrypted message columns on public.messages
-- ---------------------------------------------------------------------------------------------

alter table public.messages add column ciphertext text;
alter table public.messages add column nonce text;
alter table public.messages add column sender_key_id text;
alter table public.messages add column is_encrypted boolean not null default false;

comment on column public.messages.ciphertext is
    'Double-ratchet ciphertext (Base64). Set only for E2EE rows; read by participants.';
comment on column public.messages.nonce is
    'Symmetric nonce used to seal the ciphertext (Base64). Set only for E2EE rows.';
comment on column public.messages.sender_key_id is
    'Sender identity key fingerprint used to look up the ratchet session. Set only for E2EE rows.';
comment on column public.messages.is_encrypted is
    'True when this row carries E2EE ciphertext instead of a legacy plaintext body.';

-- A row is either legacy plaintext (body, no ciphertext) or E2EE (ciphertext, no body).
-- `body` may already be null on legacy rows (audio, location, deleted), so the legacy
-- branch only constrains the ciphertext columns.
alter table public.messages add constraint e2ee_content_exclusivity check (
    case
        when is_encrypted then
            body is null
            and ciphertext is not null and ciphertext <> ''
            and nonce is not null and nonce <> ''
            and sender_key_id is not null and sender_key_id <> ''
        else
            ciphertext is null and nonce is null and sender_key_id is null
    end
);

-- `messages_body_by_kind` (20261011120000_message_actions.sql) requires a body for `text`
-- rows. An encrypted text message has no body, so the constraint is re-issued with the
-- encrypted case first; every other rule is unchanged.
alter table public.messages drop constraint messages_body_by_kind;

alter table public.messages add constraint messages_body_by_kind check (
    case
        when deleted_at is not null then body is null
        when is_encrypted then body is null
        when kind = 'text' then body is not null
        when kind in ('audio', 'location') then body is null
        else true
    end
);

-- E2EE rows are read page by page like plaintext ones.
create index messages_conversation_encrypted_idx
    on public.messages (conversation_id, created_at desc, id desc)
    where is_encrypted and deleted_at is null;

-- ---------------------------------------------------------------------------------------------
-- 3. RPCs (RLS still guards access, never content)
-- ---------------------------------------------------------------------------------------------

-- Stores an E2EE message from the current user and returns it. Idempotent per
-- (sender_id, client_id): retrying after a lost response never duplicates, and the
-- same client_id must reuse the same ciphertext/nonce on retry.
--
-- security definer like `send_message`: `messages` has a SELECT-only RLS policy (rows are
-- written by RPCs), so the explicit participant check below is what authorizes the insert.
create function public.send_encrypted_message(
    p_conversation_id uuid,
    p_client_id uuid,
    p_ciphertext text,
    p_nonce text,
    p_sender_key_id text,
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
begin
    if me is null then
        raise exception 'not_authenticated' using errcode = 'EE401';
    end if;
    if p_client_id is null
        or p_ciphertext is null or p_ciphertext = ''
        or p_nonce is null or p_nonce = ''
        or p_sender_key_id is null or p_sender_key_id = ''
        or p_kind is null or p_kind = 'system'
    then
        raise exception 'invalid_message' using errcode = 'EE008';
    end if;
    -- Sealed payloads are bounded like plaintext bodies (4000 chars) with room for Base64.
    if char_length(p_ciphertext) > 65536 or char_length(p_nonce) > 256 or char_length(p_sender_key_id) > 256 then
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

    insert into public.messages (
        conversation_id, sender_id, client_id, kind, ciphertext, nonce, sender_key_id, is_encrypted
    )
    values (
        p_conversation_id, me, p_client_id, p_kind, p_ciphertext, p_nonce, p_sender_key_id, true
    )
    on conflict on constraint messages_sender_client_key do nothing
    returning * into saved;

    if saved.id is null then
        select m.* into saved
        from public.messages m
        where m.sender_id = me
          and m.client_id = p_client_id;

        -- The same client id was already used for another conversation: a client bug, not a retry.
        if saved.conversation_id <> p_conversation_id then
            raise exception 'invalid_message' using errcode = 'EE008';
        end if;
    end if;

    return saved;
end;
$$;

-- One page of E2EE rows, newest first. Returns ciphertext; the client decrypts locally.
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
          or (m.created_at, m.id) < (
              p_before_created_at,
              coalesce(p_before_id, 'ffffffff-ffff-ffff-ffff-ffffffffffff'::uuid)
          )
      )
    order by m.created_at desc, m.id desc
    limit least(greatest(coalesce(p_limit, 50), 1), 100);
$$;

-- RPCs are for signed-in users only.
revoke execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind)
    from public, anon;
revoke execute on function public.get_encrypted_messages(uuid, timestamptz, uuid, integer)
    from public, anon;
grant execute on function public.send_encrypted_message(uuid, uuid, text, text, text, public.message_kind)
    to authenticated;
grant execute on function public.get_encrypted_messages(uuid, timestamptz, uuid, integer)
    to authenticated;

-- Realtime: conversation broadcasts are already authorized by the
-- "Participants can receive/send conversation broadcasts" policies on realtime.messages
-- (20261008200000_messaging.sql). Ciphertext travels on the same private channel, so
-- this migration adds no policy there.

notify pgrst, 'reload schema';
