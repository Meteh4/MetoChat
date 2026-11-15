-- P03-040 — additive canonical MLS message contract.
--
-- `public.messages` and `send_mls_message` are the currently deployed outbound/read path. Keep
-- them unchanged: this table is the separate server acceptance ledger that the forthcoming commit
-- RPC (P03-041) will use. It stores the opaque transport and its binding, never plaintext or
-- legacy ciphertext, and is deliberately not writable/readable through the client table surface.
--
-- The canonical identity is the conversation, opaque MLS GroupId, committed epoch, and the one
-- client-generated message ID. The wider conversation/client key also prevents a client ID from
-- being reused at another epoch or after a GroupId change; P03-045 relies on that fail-closed
-- boundary instead of allowing a blind re-encryption under a new epoch.

create table public.mls_messages (
    id uuid primary key default gen_random_uuid(),
    conversation_id uuid not null references public.conversations (id) on delete cascade,
    sender_id uuid not null references public.profiles (id) on delete cascade,

    -- Canonical MLS routing and retry identity. GroupId remains opaque to PostgreSQL.
    group_id text not null,
    epoch bigint not null,
    client_id uuid not null,

    -- The transport is an opaque Base64url MlsTransportEnvelope. The digest binds the exact
    -- serialized MLS application message bytes; neither field is decrypted or interpreted here.
    mls_transport text not null,
    mls_message_digest text not null,
    accepted_at timestamptz not null default now(),

    constraint mls_messages_group_id_shape check (
        char_length(group_id) between 2 and 340
        and group_id ~ '^[A-Za-z0-9_-]+$'
    ),
    constraint mls_messages_epoch_nonnegative check (epoch >= 0),
    constraint mls_messages_transport_shape check (
        char_length(mls_transport) between 1 and 1400000
        and mls_transport ~ '^[A-Za-z0-9_-]+$'
    ),
    constraint mls_messages_digest_shape check (
        mls_message_digest ~ '^[A-Za-z0-9_-]{43}$'
    ),

    -- P03-040's canonical server identity: no two rows may represent one exact send attempt.
    constraint mls_messages_conversation_group_epoch_client_key
        unique (conversation_id, group_id, epoch, client_id),

    -- A canonical client ID is not a new attempt when the epoch or GroupId changes. Keep this
    -- narrower uniqueness boundary explicit so a future RPC cannot accidentally use the wider
    -- four-column key as permission to accept a re-encryption of an unknown delivery.
    constraint mls_messages_conversation_client_key
        unique (conversation_id, client_id)
);

comment on table public.mls_messages is
    'Additive MLS canonical-message acceptance ledger. P03-041 writes it through a validated RPC; the opaque transport is never a plaintext or legacy-ciphertext message row.';
comment on column public.mls_messages.group_id is
    'Canonical unpadded Base64url MLS GroupId. It is opaque to the server and is part of the canonical retry identity.';
comment on column public.mls_messages.epoch is
    'Non-negative committed MLS epoch bound to the exact serialized application message.';
comment on column public.mls_messages.client_id is
    'Canonical client-generated message ID. It cannot be reused in another epoch or GroupId within the conversation.';
comment on column public.mls_messages.mls_transport is
    'Opaque canonical Base64url MlsTransportEnvelope; the server does not decrypt or reinterpret its MLS payload.';
comment on column public.mls_messages.mls_message_digest is
    'Canonical Base64url SHA-256 of the serialized MLS application message bytes.';
comment on constraint mls_messages_conversation_group_epoch_client_key on public.mls_messages is
    'One canonical row per conversation, GroupId, epoch, and client message ID.';
comment on constraint mls_messages_conversation_client_key on public.mls_messages is
    'A client message ID cannot be replayed as a different epoch or GroupId in the same conversation.';

-- The client must use the future validated RPC rather than inserting an acceptance row or reading
-- opaque transport metadata directly. SECURITY DEFINER functions owned by the database owner can
-- still write this table without granting table privileges to API roles.
alter table public.mls_messages enable row level security;
revoke all on public.mls_messages from public, anon, authenticated;

notify pgrst, 'reload schema';
