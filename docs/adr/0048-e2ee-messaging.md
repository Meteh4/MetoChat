# ADR 0048: End-to-End Encrypted Messaging (Signal-style Double Ratchet)

- **Status:** Accepted
- **Date:** 2026-10-25
- **Owners:** security-architect, security-appsec-engineer
- **Reviewed by:** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin Developer (see docs/reviews/2026-10-25-e2ee-multidisciplinary-review.md)

---

## 1. Context

MetoChat currently protects **message access** via RLS (conversation participants only) but not **message content**: Supabase, database backups, Storage objects, and Edge Functions can all read plaintext `body` and media. RLS is an access control, not content confidentiality.

E2EE (task `arena/e76271f9-metochat`) adds content confidentiality so that message *content* is decryptable only by conversation endpoints. Metadata (who talked to whom, when, conversation membership, unread counts, push triggers) remains server-visible by design — an explicit trade-off documented in §6.

Chosen approach: **separate architecture** (task statement), Signal-style **Double Ratchet** on top of the existing Supabase transport, changing **Storage** + **RPC schema**. Migration is **dual-write**: new conversations are E2EE-only; existing plaintext conversations keep working unchanged.

---

## 2. Decision

### 2.1 Cryptography: Signal-style Double Ratchet

Not MLS (per task owner choice). The Double Ratchet gives:

- **Forward secrecy**: compromising a device key today does not expose past messages.
- **Post-compromise security**: healing after key compromise via ratchet advancement on each new message.
- **Deniable authentication** (optional future).

**Do not roll our own crypto.** A thin `core:crypto` module wraps one audited library per KMP target:

| Target | Library (proposal) |
|---|---|
| Android / JVM | `libsignal-protocol-java` / Signal Protocol Kotlin |
| iOS | `SignalProtocolKit` (Swift) via `expect/actual` |
| Desktop (JVM) | `libsignal-protocol-java` |

`core:crypto` exposes a tiny, reviewable boundary:

```kotlin
expect object CryptoPlatform {
    fun generateIdentityKeyPair(): KeyPair
    fun generatePreKey(signed: Boolean): PreKey
    fun encryptSession(remotePublicKey: PublicKey, plaintext: ByteArray): EncryptedMessage
    fun decryptSession(ciphertext: ByteArray): ByteArray
    fun trustDevice(userId: UserId, deviceId: DeviceId, fingerprint: String): TrustDecision
}
```

All ciphertext/nonce/key metadata is `ByteArray`, serialized as Base64 over the wire per R-DC-6 (`ignoreUnknownKeys`, `explicitNulls = false`).

### 2.2 Key model

- One **identity key pair** per installation (device), generated on first sign-in after key backup/recovery setup.
- **Signed prekeys** + **one-time prekeys** uploaded to Supabase (transport only, never read).
- Device public keys / fingerprints stored in a new `device_keys` table; RLS lets participants read each other's keys for session setup.
- Trust model: **trust-on-first-use (TOFU)** with optional manual safety-number verification (per UX decision). Untrusted/new devices show a badge in the conversation header; the user can verify via QR / safety-number compare.

### 2.3 Message flow (new E2EE conversations)

1. Sender fetches receiver's device public key + prekey from Supabase (`security invoker`, RLS).
2. Sender runs Double Ratchet `encryptSession` locally → `ciphertext` + `nonce` + `senderKeyId`.
3. Client uploads media (if any) to Supabase Storage **already client-encrypted** (per §8.6 flow unchanged; payload is ciphertext).
4. Client calls `send_encrypted_message(p_conversation_id, p_client_id, p_ciphertext bytea, p_nonce bytea, p_key_id uuid)` → stored row; `body` stays `NULL`.
5. Realtime `messages_changed` Broadcast (private channel `conversation:<id>`) carries ciphertext-only refresh signal.
6. Receiver decrypts locally via `decryptSession` on `Dispatchers.Default`; decrypted content cached in-memory by stable row key, **never** written to Room as plaintext.

### 2.4 Storage / RPC schema changes

New columns on `public.messages` (nullable; legacy plaintext keeps `body`, E2EE sets `body = NULL`):

```sql
alter table public.messages add column ciphertext bytea;
alter table public.messages add column nonce bytea;
alter table public.messages add column sender_key_id uuid references public.device_keys(id);
alter table public.messages add column is_encrypted boolean not null default false;

-- Legacy messages keep body; E2EE messages keep body null.
alter table public.messages add constraint e2ee_content_exclusivity
    check ((body is null) <> (is_encrypted));
```

New RPCs (`security invoker`, RLS unchanged — server still cannot read content):

```sql
create function public.send_encrypted_message(
    p_conversation_id uuid, p_client_id uuid,
    p_ciphertext bytea, p_nonce bytea, p_key_id uuid
) returns public.messages language plpgsql security definer ...

create function public.get_encrypted_messages(
    p_conversation_id uuid, p_before_created_at timestamptz default null,
    p_before_id uuid default null, p_limit integer default 50
) returns setof public.messages language sql stable security invoker ...
```

`mark_conversation_read` unchanged (operates on metadata cursor, not content). `get_my_conversations` last-message preview shows `"Encrypted message"` placeholder when undecrypted.

### 2.5 Device keys table (new)

```sql
create table public.device_keys (
    id uuid primary key default gen_random_uuid(),
    user_id uuid not null references public.profiles(id) on delete cascade,
    device_id text not null,
    public_key bytea not null,
    fingerprint text not null,
    created_at timestamptz not null default now(),
    unique (user_id, device_id)
);
```

RLS: owners read/write; conversation participants read (for session setup).

### 2.6 Media

Client encrypts file → upload to Storage bucket → `send_encrypted_message` stores path + ciphertext metadata. Viewer decrypts before rendering; large files streamed, not `readBytes()` in memory.

### 2.7 Push notifications

Ciphertext cannot be shown → generic `"Yeni mesaj"` per existing per-chat mute settings (ADR 0013). Sender may opt-in to share link-preview data via `unfurl-link` (server cannot extract metadata from ciphertext).

### 2.8 Offline-first / Room

Room entities store `ciphertext`, `nonce`, `sender_key_id`, `is_encrypted`. Decrypted text is a short-lived in-memory cache keyed by `(senderId, clientId)`; Row-level decryption failure does not break the list. Composer drafts (ADR 0034) remain device-local plaintext until sent — documented disclosure.

### 2.9 Key backup / recovery

Key loss = message loss. Encrypted key export to account or recovery-phrase onboarding with explicit "lose backup = lose history" disclosure (per UX). Not covered in this ADR's first iteration; follow-up task.

### 2.10 DSAR / export-user-data

Exported data contains ciphertext only — plaintext not exportable from server. Documented impact.

---

## 3. Consequences

- `core:crypto` module added; `expect/actual` per target; reviewed by security-architect + security-appsec-engineer before UI work.
- Dual-write migration: `send_message` (legacy) and `send_encrypted_message` (new) coexist.
- `MessageContent` gains `Encrypted(ciphertext, nonce, keyId)` subtype; `Message.isEncrypted` helper.
- Compose chat screen decrypts off main thread (`Dispatchers.Default`), caches by stable row key `"senderId:clientId"`.
- Push, search, link previews, and last-message previews degrade gracefully for undecryptable content.

---

## 4. Open items (follow-up)

- Group chat Double Ratchet (sender keys / group session) — out of scope for 1:1 MVP.
- Key backup / recovery phrase UI.
- Manual safety-number verification flow (beyond TOFU badge).
- Cross-target interop test vectors (Android ↔ iOS ↔ Desktop).