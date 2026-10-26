# Architectural & Implementation Review: End-to-End Encryption (E2EE) — MLS / Signal

- **Date:** 2026-10-25
- **Branch:** `arena/e76271f9-metochat` (from `main` @ `4e5be7e`)
- **Task:** E2EE (Ne: E2EE · Nasıl: ayrı mimari, MLS/Signal; Storage + RPC şemasını değiştirir · Neden: RLS erişim korur, içerik korumaz)
- **Security owners (task):** `security-architect`, `security-appsec-engineer`
- **Reviewers (this review):** Senior UI Designer, Senior UX Designer, Senior Compose Multiplatform Developer, Senior Kotlin Developer
- **Verdict:** **CONDITIONAL PASS** — feasible, but it is a **re-architecture of the messaging data plane**, not a drop-in feature. It must not reach `main` without security sign-off **and** sign-off from all four roles below.

---

## 1. Executive summary

E2EE means message *content* is decryptable only by the conversation endpoints. Supabase/Postgres/Storage sees only ciphertext and never the key.

What the task statement already captures correctly:

| Element | Meaning for MetoChat |
|---|---|
| **Ne (What)** | E2EE for message content (text + media). |
| **Nasıl (How)** | Separate architecture — MLS (Messaging Layer Security) or Signal-style Double Ratchet — on top of the existing Supabase transport. Changes **Storage** + **RPC schema**. |
| **Neden (Why)** | RLS currently protects **access** (who can read which conversation) but not **content** (Supabase, DB backups, Storage objects, Edge Functions can all see plaintext `body` and media). E2EE adds content confidentiality even if the server is compromised. |

**Scope boundary agreed for this review:** E2EE covers *message content*. Metadata (who talked to whom, when, conversation membership, unread counts, push triggers) remains visible to the server as today — that is an explicit, documented trade-off, not a gap.

---

## 2. Baseline today (from the repo)

Relevant existing artifacts (all on `main`):

- `supabase/migrations/20261008200000_messaging.sql` — `public.messages(body text NOT NULL, sender_id, client_id, ...)`, RLS select-only for participants, `send_message(p_body text)` (`security definer`), `get_messages(...)` (`security invoker`), `mark_conversation_read`.
- `PROJECT_RULES.md` §8.3 / §8.5 / §8.6 — writes go through idempotent RPCs; reads are RLS-protected; media is uploaded to Supabase Storage **first** and committed via RPC; realtime uses database Broadcast on private channels (`conversation:<id>`, `inbox:<uid>`); payloads are refresh signals only.
- `core:data` — `OfflineFirstMessageRepository` + Room 3 offline cache + outbox; `OfflineFirstComposerDraftRepository` (local drafts).
- `feature:chat:impl` — Compose Multiplatform `ChatScreen` / `ChatViewModel` (MVI: `ChatUiState`, `ChatAction`, `ChatEffect`), `LazyColumn` with `reverseLayout`, stable row key `"senderId:clientId"`, `TextFieldState` composer (R-PERF-10).
- `supabase/` — Storage buckets (`chat-media`, …), Edge Functions (`send-push`, `unfurl-link`, `export-user-data`), Realtime authorization policies.

**Bottom line:** plaintext `body` flows: Compose → `send_message` RPC → Postgres → peers via `get_messages`, plus Broadcast refresh signals. Media: client → Storage bucket → RPC. This is exactly what E2EE must re-route through encryption/decryption endpoints.

---

## 3. Role-by-role evaluations

---

### A. Senior UI Designer

**Overall assessment.** E2EE adds new UI states that do not exist today: encrypted/unlocked indicator, key verification, safety-number comparison, device list, "new device linked" banner, unverified-device warning, and a "message could not be decrypted" empty/placeholder state. These must feel like part of MetoChat's existing design language (MetoChatTheme, Material 3, liquid-glass accents from ADR 0010/0011), not a security bolt-on.

**Affected areas (UI).**
- Chat list row: last-message preview cannot show plaintext when the client hasn't decrypted it → "Encrypted message" placeholder or last known decrypted preview.
- Chat row: encrypted-state lock icon (locked / unlocked / unverified), per-message decryption-failed state.
- Conversation header: "End-to-end encrypted" badge + verification status (verified / unverified / expired).
- New screens/components: device list (linked devices, rename, remove), safety-number/QR verification sheet, key backup/recovery onboarding, group re-key notice ("X left/joined — group key rotated"), "could not decrypt" empty state.
- Media viewer: encrypted media must be decrypted before rendering; show decryption state instead of raw URL.

**Design-system implications.**
- Add encrypted-state icons + colors to `core:designsystem` (MetoChatTheme) with dark/light variants.
- Accessibility: every lock/badge/banner needs `contentDescription`; TalkBack/VoiceOver labels for verification status; contrast ≥ WCAG AA for status chips.
- No new custom glyphs that ship as un-scoped SVG; reuse `composeResources/drawable` pattern used by sticker bolts.

**Risks.**
- Designing "encrypted but searchable" previews: link previews (ADR 0045), message search (ADR 0026/0042), and "last message" previews break if ciphertext is shown. UX must define exactly what is shown pre-decryption.
- Visual clutter: verification badges on every row are noise; surface status at conversation level + per-message only when state changes.

**Recommendations.**
1. Figma user flows (not just screens): first-time key setup, device linking via QR, safety-number compare, group re-key, decryption failure.
2. Define an `EncryptedMessageState` visual language: `sealed` UI state (`Encrypted`, `Decrypting`, `Decrypted`, `Failed`) mapped to icon + subtitle.
3. Approve a11y spec before any Compose work begins.

**Done criteria (UI).**
- [ ] Figma flows + dark/light variants reviewed
- [ ] Design-system tokens/components for encrypted states added
- [ ] a11y checklist (TalkBack/VoiceOver, contrast, focus order) signed off

---

### B. Senior UX Designer

**Overall assessment.** The biggest UX risk of E2EE is **friction at the wrong moment**: key setup during onboarding, device-linking QR flows, safety-number verification, and "you cannot read old messages on this device" (the classic Signal new-device problem). MetoChat's current experience is seamless (instant offline chat list, optimistic sending, drafts preserved across app close — ADR 0034). E2EE must not regress that.

**Affected areas (UX).**
- **Onboarding / key setup:** key-pair generation on first sign-in, recovery phrase or encrypted key backup to the account, "lose backup = lose history" disclosure.
- **Device linking:** QR-linked new device (like Signal/WhatsApp), session list in Profile, remote logout.
- **Trust model:** trust-on-first-use (TOFU) vs explicit verification; "unverified device" badge and upgrade path.
- **Group re-key:** add/remove member → group key rotation → visible notice ("Group key rotated"). Deciding *when* to rotate (immediately on remove is security-critical; on add is privacy-critical).
- **Push notifications:** ciphertext cannot be shown → "Yeni mesaj" instead of content preview; per-chat mute already exists (ADR 0013), keep it.
- **Offline-first:** messages are stored encrypted on device; decryption happens client-side. Drafts (ADR 0034) remain local plaintext until sent — clarify that drafts are device-local.
- **Search / link unfurl:** server cannot match ciphertext → client-side search over decrypted history only; unfurl-link Edge Function cannot extract metadata from encrypted text (sender must opt-in to share link preview data).

**Risks.**
- Users abandoning setup at key backup → accounts without recovery → lost history → support burden.
- "Why can't I see old messages on my new phone?" — needs a clear, non-technical explanation at device-linking time.
- Group re-key notices causing alarm fatigue if shown too often.

**Recommendations.**
1. Map the full journey: sign-in → key creation/backup → first chat → device linking → group re-key → push with no content → decryption failure.
2. Choose one trust model (TOFU with optional manual verification, or explicit verification for all new devices) and document it in the ADR.
3. Draft UX copy for: "Encrypted — only you and [peer] can read this", "New device linked", "Safety number changed", "Message couldn't be decrypted".

**Done criteria (UX).**
- [ ] End-to-end journey map (all 3 platforms) approved
- [ ] Copy + tone for security states written
- [ ] Usability-test plan for key backup + device linking defined

---

### C. Senior Compose Multiplatform Developer

**Overall assessment.** Compose Multiplatform is well suited here because the crypto/decryption logic lives in common Kotlin and the UI is shared. The danger is **performance on the main thread**: decryption must never run during composition or in a `LazyColumn` item lambda. MetoChat already precomputes chat items off the main thread (`buildChatItems` on `Dispatchers.Default`, ADR 0002 §7) — that pattern must be extended to decryption.

**Affected areas (Compose/UI layer).**
- `feature:chat:impl/ui/ChatViewModel.kt` — MVI `ChatUiState`/`ChatAction`/`ChatEffect`; add `DecryptMessage` action and decrypted-content state keyed by `(senderId, clientId)`.
- `ChatScreen.kt` — `LazyColumn` reverseLayout; rows must not decrypt during `Item` composition. Decrypt once in the ViewModel/use-case scope and cache by stable key.
- `TextFieldState` composer — outgoing plaintext is encrypted by the use-case before `send_message`; composer itself stays plaintext (local draft).
- Realtime — `messages_changed` Broadcast carries ciphertext only; client decrypts before merging into the store (`core:data`).
- `core:database` Room — entities store ciphertext blobs (`ciphertext bytea`, `nonce bytea`, `key_id`). Decrypted text may be a short-lived in-memory cache, not a Room column (otherwise E2EE is theater on the device).
- Multiplatform expectations — UI components in `commonMain`; platform-specific bits (QR scanner for device linking, file picker for encrypted media) in `androidMain`/`iosMain`/`desktopMain` following the existing `Platform.android.kt` / `Platform.kt` pattern.

**Risks.**
- Re-decrypting on every recomposition → jank and battery drain. Memoize decrypted content per message key.
- Decrypting 50-message first page on screen open → visible splash/stagger. Decrypt lazily (visible rows first), show skeleton/lock placeholder for the rest.
- A single undecryptable message must not break the whole list; row-level error state, list stays usable.
- Media: decrypt before rendering in the photo/video viewer; large files need streaming decryption, not `readBytes()` in memory.

**Recommendations.**
1. Add `MessageContent.Encrypted(ciphertext, nonce, keyId)` + a `DecryptedMessage` state holder; keep the sealed `MessageContent` hierarchy extensible (as ADR 0002 §Consequences anticipates).
2. `DecryptMessageUseCase` invoked from `ChatViewModel` on `Dispatchers.Default`, results collected into a `Map<MessageId, DecryptedContent>` state flow; UI observes it.
3. Row UI: `when (decryptionState) { is Success → show text; is Failure → show "Encrypted message · could not decrypt" + retry; is Loading → skeleton }`.

**Done criteria (Compose).**
- [ ] No decryption on main thread; verified on Android host tests + Desktop run
- [ ] Decrypted content cached by stable row key; no recomposition-triggered re-decryption
- [ ] Row-level decryption failure doesn't break the list
- [ ] All three targets (Android, iOS, Desktop) compile and run the chat screen

---

### D. Senior Kotlin Developer

**Overall assessment.** This is where the security guarantee lives. **Do not roll your own crypto.** The Kotlin implementation must wrap an audited library (libsignal-protocol-java/Kotlin for Signal-style, or an MLS implementation such as Messaging Layer Security reference code) and expose a small, reviewable domain boundary. KMP target differences (JVM/Android vs iOS CryptoKit vs Desktop BouncyCastle) must be handled with `expect/actual`, not `#if` style duplication.

**Affected areas (Kotlin / backend schema).**
- New module (proposal): `core:crypto` — `expect/actual` encryption boundary: `generateDeviceKey()`, `encryptMessage(plaintext, recipientKeys) → ciphertext`, `decryptMessage(ciphertext) → plaintext`, key trust decisions (`Trusted / Untrusted / Unknown`).
- `core:model` — new message model: `EncryptedMessage(ciphertext: ByteArray, nonce: ByteArray, keyId: KeyId)`; existing `Message.body` deprecated for new E2EE conversations.
- `core:domain` — `EncryptionRepository` interface + `EncryptMessageUseCase`, `DecryptMessageUseCase`, `DeviceTrustUseCase`; error codes `E2EE001 decryption_failed`, `E2EE002 key_untrusted`, `E2EE003 key_missing`.
- `core:network` — RPCs change: `send_encrypted_message(p_ciphertext bytea, p_nonce bytea, p_key_id uuid, ...)`, `get_encrypted_messages` returns ciphertext; `security invoker` RLS unchanged (server still can't read content). `send_message` for legacy plaintext conversations can stay during migration.
- `supabase/migrations` — new columns on `messages`: `ciphertext bytea`, `nonce bytea`, `sender_key_id uuid`; `body` kept nullable for backward compatibility; media uploaded **already client-encrypted** to Storage (`ADR 0003` / §8.6 flow unchanged, payload is ciphertext).
- Key distribution: device public keys / signed prekeys / one-time prekeys (Signal) or MLS ratchet tree + welcome messages stored in Supabase — server transports them, never reads them.
- Serialization: `@Serializable` ciphertext as Base64 or `ByteArray` via kotlinx.serialization; keep `ignoreUnknownKeys`, `explicitNulls = false` per R-DC-6.

**Risks.**
- Cross-platform interop: an Android-encrypted message must decrypt identically on iOS and Desktop. Needs vector test vectors and CI cross-target tests.
- Key loss = message loss. Backup/recovery strategy (encrypted key export to account or recovery phrase) is a data-loss requirement, not optional.
- Idempotent retry: `send_message` idempotency by `(sender_id, client_id)` must survive encryption nonce handling — same `client_id` must reuse the same ciphertext on retry.
- `export-user-data` DSAR (ADR 0037): exported data contains ciphertext only — document that plaintext is not exportable from the server.

**Recommendations.**
1. Write `core:crypto` as a thin `expect/actual` wrapper over one audited library per target; security-architect + security-appsec-engineer review the boundary before any UI work.
2. Migration strategy: dual-write period (new messages E2EE; old messages remain plaintext and readable). Do not re-encrypt history silently — that breaks `get_messages` pagination and offline cache.
3. Unit tests: encrypt/decrypt round-trip on all 3 targets, corrupt-ciphertext handling, retry idempotency, key rotation + group re-key, DSAR export shape.

**Done criteria (Kotlin).**
- [ ] `core:crypto` module compiles on android/ios/jvm; `expect/actual` boundary documented
- [ ] RPC + storage migration SQL written and tested against a throwaway Supabase project
- [ ] Cross-target interop test vectors pass
- [ ] security-architect + security-appsec-engineer sign-off on crypto boundary

---

## 4. Cross-role decision points (must be resolved together)

| Decision | Roles involved | Why it matters |
|---|---|---|
| Trust model: TOFU vs explicit verification for every new device | UX + UI + Kotlin | Determines onboarding friction and badge frequency |
| "Last message preview" when undecrypted | UI + UX + Compose | What the chat list shows before first decryption |
| Push notification content | UX + Kotlin | Ciphertext cannot be in push → generic "Yeni mesaj" |
| New device: access to old history? | UX + Kotlin | E2EE implies no server-mediated history sync; needs honest UX |
| Group re-key trigger + notice | UX + UI + Kotlin | Remove-member must rotate key; add-member rotates for forward secrecy |
| Media encryption scope | Kotlin + UI | Client-encrypt before Storage bucket upload; viewer decrypts |

---

## 5. Recommended ADR outline & migration shape

**New ADR (proposal):** `docs/adr/0048-e2ee-messaging.md` — record: threat model, library choice (Signal/MLS), key model (device keys, prekeys, MLS tree), group re-key policy, media flow, push policy, offline/Room handling, key backup/recovery, and the explicit metadata-not-encrypted trade-off.

**Storage/RPC migration sketch (SQL direction, not final DDL):**

```sql
-- New columns for E2EE conversations; body kept nullable for legacy messages.
alter table public.messages add column ciphertext bytea;
alter table public.messages add column nonce bytea;
alter table public.messages add column sender_key_id uuid references public.device_keys(id);

-- New RPCs (security invoker, RLS unchanged):
-- send_encrypted_message(p_conversation_id, p_client_id, p_ciphertext bytea, p_nonce bytea, p_key_id uuid)
-- get_encrypted_messages(...) returns ciphertext; client decrypts
-- mark_conversation_read unchanged (cursor on metadata, not content)
```

Existing `send_message`/`get_messages` remain for legacy conversations during a dual-write migration window. Media: client encrypts file → upload to Storage bucket → RPC stores reference; unchanged flow, encrypted payload.

---

## 6. PR Checklist — Definition of Done (per role)

**Senior UI Designer**
- [ ] Encrypted-state components + icons added to `core:designsystem`, dark/light
- [ ] Verification sheet, device list, group re-key notice, "cannot decrypt" state designed
- [ ] a11y: content descriptions, TalkBack/VoiceOver, contrast checked

**Senior UX Designer**
- [ ] Journey map approved (key backup, device linking, trust model, re-key, push)
- [ ] UX copy for all security states written
- [ ] New-device history-limitation disclosure designed

**Senior Compose Multiplatform Developer**
- [ ] Decryption off main thread (`Dispatchers.Default`), cached by row key
- [ ] Row-level decryption failure handled without breaking the list
- [ ] Encrypted composer flow: plaintext → use-case → encrypted RPC
- [ ] Chat screen runs on Android, iOS, Desktop

**Senior Kotlin Developer**
- [ ] `core:crypto` expect/actual wrapper over audited library; reviewed by security-architect/appsec
- [ ] RPC + storage migration SQL applied and tested on throwaway Supabase project
- [ ] Cross-target interop test vectors (Android ↔ iOS ↔ Desktop)
- [ ] `E2EE*` error codes mapped to domain errors (`core:model/message/MessageError.kt` pattern)
- [ ] security-architect + security-appsec-engineer sign-off

**Shared / security owners**
- [ ] ADR `0048-e2ee-messaging.md` accepted
- [ ] Threat model documented (content encrypted; metadata not)
- [ ] Key backup/recovery story + data-loss disclosure
- [ ] `export-user-data` DSAR impact documented

---

## 7. Final verdict

**CONDITIONAL PASS.** E2EE is the right answer to "RLS protects access, not content," and the task statement's direction (separate MLS/Signal architecture, Storage + RPC schema change) is correct. But it touches every layer — SQL, RPCs, crypto boundary, Room cache, Compose chat screen, push, DSAR export — so it ships only with:

1. `security-architect` + `security-appsec-engineer` sign-off (task owners), and
2. Sign-off from all four roles reviewed above (UI, UX, Compose Multiplatform, Kotlin).

Until then, keep the work on a feature branch (`arena/e76271f9-metochat` or a dedicated `e2ee-` branch off it) and do **not** merge into `main`.

---

*Review method: architectural & implementation review against repo baseline (supabase/migrations, PROJECT_RULES §8, ADR 0002/0003/0013/0034/0037/0045, core:network/core:data/core:domain, feature:chat:impl). Format follows docs/reviews/ precedent.*