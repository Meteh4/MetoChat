# Supabase authorization and trust-boundary matrix

- **Roadmap task:** P00-061
- **Date:** 2026-11-08
- **Status:** Repository-defined baseline. Live deployed drift, grants, cron state, and function versions require owner manual evidence under P00-B; this document does not check those owner tasks.
- **Backend decision:** Supabase remains the backend. **Current (ADR 0087, 2026-12-27): Supabase is a trusted plaintext content store** — message content and attachment files are stored server-side as sent, so the operator (or anyone with database/service access) can read them. The zero-knowledge target below is the removed design.
- **Protocol role (2026-11-08, superseded by ADR 0087):** with MLS selected (OpenMLS 0.9.2, P00-010), Supabase was to be the **Delivery Service** (KeyPackage directory, commit/proposal log, Welcome delivery) and **not** the Authentication Service. Neither role exists any more: there is no MLS directory or leaf validation, and the server stores content itself. The tables below are retained as the historical target design; §2's `device_keys`/`group_sender_keys`/MLS rows and §3's ciphertext rows describe surfaces dropped by `20270119120000_plaintext_messaging.sql`.

## 1. Roles

| Role | Trust level | Allowed secret exposure | Notes |
| --- | --- | --- | --- |
| `anon` | Unauthenticated client | Publishable/anon key only | Must not read protected user content or execute privileged maintenance RPCs. |
| `authenticated` | User Auth JWT | Publishable/anon key + user session | RLS/RPC authorization is necessary but not cryptographic identity authentication. |
| `service_role` / backend admin | Operator-only | Backend secrets, provider credentials, Vault secrets | Never embedded in client source/build config. Bypasses RLS; all use must be server-side and audited. |
| Edge Function runtime | Server-side | Function secrets and provider credentials | Must validate caller/shared secret where applicable and avoid logging content/keys/tokens. |
| pg_cron / database owner | Operator-only | Owner privileges | Maintenance jobs must be fail-closed and must not use direct SQL Storage deletion. |
| APNs/FCM provider | External processor | Push token and payload metadata | MLS payload must be generic; provider acceptance is not message delivery/read proof and cannot advance group state. |

## 2. Table and RPC surfaces

| Surface | Caller role | Grant/RLS boundary | Secret exposure | Residual metadata | Current gap / roadmap closure |
| --- | --- | --- | --- | --- | --- |
| Auth sessions | `authenticated`, Supabase Auth | GoTrue session lifecycle; local scope revokes current session | Refresh/access tokens on client; no private E2EE keys | Account ID, session/device timing, IP/provider metadata | P02-029…P02-035 cleanup assurance; Auth logout is not crypto-device revocation. |
| `profiles`, friendships, blocks, reports | `authenticated` | Own-profile/social-graph policies; blocked relationship refusal must not leak private reason | No message keys | Display name, username, avatar path, social graph, block/report existence | P09 metadata inventory; keep generic refusal copy. |
| `conversations`, `conversation_participants` | `authenticated` | Participant-scoped reads; group admin RPCs for membership/role changes | No group plaintext keys | Conversation ID, kind, title, membership, role, group photo path | P04 authenticated commits plus client credential validation; the server roster alone is not the cryptographic member set. |
| `messages`, tombstones, hidden markers, reactions, stars, mentions | `authenticated` | Participant-scoped RPC reads/writes; message security write guard | Ciphertext only for sealed rows; no plaintext body for protected writes | Sender, conversation, client ID, kind, timestamps, size, tombstone/reaction metadata | P03/P05 encrypted envelopes/events; P09-064 write-guard regression. |
| `message_attachments`, `sticker_packs`, `sticker_pack_items` | `authenticated` | Owner/participant Storage-path verification and table policies | File keys must travel inside sealed message content, not Storage metadata | Object path, size, MIME, reference existence | P06 registry must cover sealed media, group photos, sticker backups, and exports. |
| `device_keys`, `key_backups`, `device_link_requests` | `authenticated` | Owner-scoped E2EE RPCs; public directory material only | Private keys never server-side; backup ciphertext opaque | Account/device ID, credential/public key, fingerprint, backup generation, linking request timing | P02 per-device leaf credential directory/PoP; P08 backup/linking validation without group-state cloning. |
| `group_sender_keys`, `group_key_deliveries` (legacy) | `authenticated` | Member/epoch-scoped distribution RPCs | Legacy epoch/sender key material encrypted to recipients | Group ID, epoch, sender, recipient device, delivery timing | Legacy read-only path; replaced for new writes by the MLS commit/Welcome surfaces below. |
| MLS KeyPackage directory (new) | `authenticated` | Owner-scoped publish; atomic single-use claim RPC with quota | Public KeyPackage only; private init keys stay on device | Account/device, ciphersuite, lifetime, stock level, claim timing | P03-012a…P03-023; single-use claim and last-resort policy are not RLS properties. |
| MLS commit/proposal log (new) | `authenticated` members | Per-group ordered append with unique group/epoch constraint; admin policy check | Commit/proposal bytes; no plaintext content | Group ID, epoch, committer leaf, roster delta, timing | P04-011…P04-014, P04-029, P04-058…P04-062; ordering does not authenticate identity. |
| MLS Welcome delivery (new) | `authenticated` target leaf | Target-leaf-scoped read; released only after commit acceptance | Welcome ciphertext decryptable only by the joining leaf | Group ID, target leaf, epoch, delivery timing | P03-078…P03-080, P04-015, P04-028. |
| MLS GroupInfo / ratchet-tree fetch (new) | `authenticated` members or authorized joiner | Group-scoped read for external commit/join | Public tree/GroupInfo only | Group ID, epoch, tree size, fetch timing | P03-080…P03-081; must match the accepted commit epoch. |
| `encrypted_poll_ballots`, poll tables | `authenticated` | Poll participant/author rules; encrypted ballot payload | Ballot content inside encrypted payload | Poll ID, voter, option IDs/timestamps depending current schema | P05 authenticated event contract and metadata minimization. |
| `device_tokens`, `notification_preferences`, conversation mutes | `authenticated` | Own-device registration/preferences | Push token is sensitive routing metadata; no message content in new-suite payload | Token, platform, user ID, preference/mute state | P07 device-bound registration and generic push. |
| `device_sessions`, `user_presence`, presence leases | `authenticated` | Own session management; privacy-scoped presence | Session tokens handled by Auth; no E2EE private keys | Device/session ID, last seen, presence visibility, lease timing | P02 distinguish Auth session vs crypto device; P09 metadata disclosure. |
| `retention_config`, `retention_run_log` | Database owner/pg_cron only for execution; config/log read restricted | Owner-only `retention_run`; no authenticated maintenance execution | No content keys | Maintenance counts/status/error text | P00-032 containment migration; P06 registry/Storage API lifecycle. |
| `dsar_export_jobs`, export objects | `authenticated` request; backend processing | Own export job; signed/download policy; rate limit | Export may contain user data; must be access-controlled and expired | Request time, status, object path, delivery method | P06-038 safe cleanup; P09 privacy review. |
| `link_preview_cache`, `link_unfurl_rate_limits` | `authenticated` via Edge/RPC; backend cache | Rate-limited unfurl; protected-chat default pending owner decision | No message keys; fetched URL may be sensitive | URL/domain, fetch time, cache object | P05-028…P05-031 link-preview policy; P06-061 cleanup. |

## 3. Storage buckets

| Bucket | Caller role | Grant/RLS boundary | Secret exposure | Residual metadata | Current gap / roadmap closure |
| --- | --- | --- | --- | --- | --- |
| `chat-media` | `authenticated` participants | Conversation-folder upload/read policies; signed URLs where used | Ciphertext objects; file keys inside sealed messages | Path, size, MIME, conversation folder, access timing | P06 registry/reference commit; no direct SQL orphan sweep. |
| `avatars` | `authenticated` owner; public/read policy depending profile | Owner upload; profile visibility policy | Usually not E2EE content; classify explicitly | Avatar path, size, profile association | P00-063 kind matrix; P09 metadata disclosure. |
| `sticker-library` | `authenticated` owner | Owner backup/read policies | Sticker art may be user content; backup reference required | Pack/item path, size, account association | P06-060 sticker lifecycle. |
| `link-previews` | Backend/Edge; limited client read if designed | Service-side fetch/cache; rate limit | Fetched remote content; no message key | URL/cache path, fetch time | P05 link policy; P06-061 cleanup. |
| `dsar-exports` | Backend writes; owner download | Own job + expiry/signed access | Export plaintext/ciphertext depending export design | Job ID, object path, expiry | P06-038/P06-054 safe cleanup and manual evidence. |
| Legacy `mls-media` | Migration cleanup only | Guarded migration checks existence before removal | Legacy ciphertext if present | Bucket/object existence | Pre-existing bucket name; unrelated to the MLS protocol despite the name. Do not infer live state; owner migration evidence required. |

## 4. Realtime surfaces

| Surface | Caller role | Grant/RLS boundary | Secret exposure | Residual metadata | Current gap / roadmap closure |
| --- | --- | --- | --- | --- | --- |
| Private conversation channels | `authenticated` participants | Realtime authorization checks membership at subscribe time; the token's own life is `jwt_exp` (read live 2026-11-16, `docs/security/revocation-latency.md` §1) and nothing here revokes it early | Hints only; no plaintext content | Topic, membership, event timing | P03-050 hints are not protocol authority; P04-020/P04-054 removal/cache limits. |
| Typing/presence broadcasts | `authenticated` participants | Current payload sender is client-supplied; membership check only | No message content | Claimed sender, topic, typing/presence timing | MC-025/P05-020…P05-022 server-stamped or signed ephemeral identity. |
| Message/read/social change hints | `authenticated` participants | RLS-backed fetch after hint | No private keys | Event type, conversation/user IDs, timing | P03/P05 authenticated fetch/dedupe; hint is not delivery proof. |

## 5. Edge Functions and push

| Surface | Caller role | Grant/RLS boundary | Secret exposure | Residual metadata | Current gap / roadmap closure |
| --- | --- | --- | --- | --- | --- |
| `send-push` | Database trigger via shared secret; provider calls | `verify_jwt=false` is acceptable only with shared-secret validation and minimal payload | APNs/FCM credentials, push secret, device tokens | Event type, target device/token, provider response | P07 generic payload, durable hint outbox, token binding, log redaction. |
| `unfurl-link` | `authenticated` client or backend caller | Rate limit and caller validation | No message keys; remote URL fetch credentials if any | URL/domain, requester, fetch time | P05 protected-chat default/consent; P09 privacy review. |
| `export-user-data` | `authenticated` owner request; backend job | Own job/rate limit/expiry | Export data and signed URL | Job status, object path, delivery method | P06 safe Storage API cleanup; P09 DSAR evidence. |
| APNs/FCM providers | External | Provider authentication | Push tokens and generic payload | Provider-side delivery metadata | P07-034 payload capture; provider acceptance is not read receipt. |

## 6. Invariants that RLS alone does not provide

1. A leaf credential/public key belongs to the approved device/account.
2. A non-last-resort KeyPackage is claimed once.
3. Ciphertext is bound to the correct group/message/sender leaf/epoch and application context.
4. MLS group state and the local message commit atomically across two stores.
5. Group membership transition is cryptographically authenticated and credential-validated by the client.
6. Commits for one group are totally ordered, and a Welcome is delivered only after its commit is accepted.
7. Divergent commit histories (forks/split views) are detected by clients rather than silently accepted.
8. Backup generation is not silently rolled back.
9. Storage physical deletion actually succeeded.
10. Push token moves only with proper device/session authority.
11. Operator-controlled key history is independently transparent (MLS does not provide this by itself; not claimed).
12. Recipient plaintext copies are erased (never claimed).
13. Group membership, leaf identity, and message timing are hidden from the Delivery Service (never claimed).

## 7. Owner verification boundary

The connector/read-only repository inspection can identify candidate surfaces, but the following remain owner manual tasks: live migration ledger export, live function definitions/hashes, cron state, Storage deletion behavior, synthetic RLS/RPC negative checks, provider payload capture, and production deployment approval. Do not mark P00-B or M-gates complete from this document alone.
