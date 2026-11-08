# MetoChat E2EE threat model

- **Roadmap task:** P00-020
- **Date:** 2026-11-08
- **Status:** Baseline threat model for Option B planning; owner decisions and manual validation remain pending.
- **Related:** `MetoChat_E2EE_Remediation_Roadmap.md`, ADR 0064, ADR 0074, `docs/security/e2ee-security-requirements.md`

## 1. Scope

This model covers MetoChat's Android/iOS clients, optional desktop scope, Supabase Auth/Postgres/Realtime/Storage/Edge Functions, push providers, local persistence, notifications, widgets/extensions, recovery, and media lifecycle. It distinguishes the current audited implementation from the proposed Option B target.

The model does not certify the live deployed Supabase environment. Live migration/function drift, cron state, Storage behavior, and device results require owner manual evidence.

## 2. Protected assets

| Asset | Confidentiality | Integrity/authenticity | Availability | Notes |
| --- | --- | --- | --- | --- |
| Message plaintext and sealed content shape | High | High | Medium | Includes text, captions, location, poll content, reply snapshots, and media keys inside sealed payloads. |
| Device private identity keys | Critical | Critical | High | Must not be shared account-wide in the new protocol. |
| DM ratchet/session state and skipped keys | Critical | Critical | High | State divergence can cause loss or reuse; no copied NSE state. |
| Group sender-chain state and epoch keys | Critical | Critical | High | Removed/revoked devices must not receive future distributions. |
| Prekeys and one-time prekey claim state | High | Critical | High | Single-use claim and replenishment are required. |
| Recovery secret and backup plaintext | Critical | Critical | Medium | Identity recovery and history access are separate. |
| Attachment content keys and ciphertext objects | High | High | Medium | Registry references must prevent accidental deletion. |
| Local drafts/outbox plaintext | High | High | Medium | Must be protected before durable persistence. |
| Verification decisions and key-history checkpoints | Medium | Critical | Medium | Silent trust changes are a security failure. |
| Push tokens and device bindings | Medium | High | Medium | Token possession alone must not move a registration. |
| Metadata: membership, timing, sizes, routing | Low/medium | Medium | Medium | Not fully hidden by Option B; must be disclosed. |

## 3. Trust boundaries

1. **User device ↔ platform OS:** Keystore/Keychain, filesystem, extensions, widgets, backup, lock screen.
2. **App process ↔ extension process:** NSE/Share/Widget must not receive copied ratchet state or new-suite private keys by accident.
3. **Client ↔ Supabase API:** Auth JWT, RLS, RPC grants, Storage policies, Realtime authorization.
4. **Supabase operator ↔ stored data:** Operator can see metadata and ciphertext, and can attempt rollback/substitution unless client checks detect it.
5. **Client ↔ push provider:** APNs/FCM see push metadata and payload; generic payload is required for the first new-suite release.
6. **Client ↔ external link/map services:** URL/IP/location leakage is outside message E2EE unless explicitly controlled.
7. **Sender device ↔ recipient devices:** Participant may be malicious; ciphertext must be bound to conversation, message, sender, recipient, and epoch/suite.
8. **Current active state ↔ historical state:** Backup/restore/linking/history transfer can reintroduce old trust or plaintext access if not validated.

## 4. Attacker capabilities and scenarios

### 4.1 Malicious or compromised Supabase operator/server

**Capabilities:** read/write database rows visible to backend, observe metadata, return altered directory responses, replay old ciphertext/backups, attempt Storage deletion, manipulate push routing, inspect Edge Function logs.

**Required mitigations:** client-side AEAD/context binding; authenticated device directory proofs; key-history checkpoints; atomic prekey claim; recipient-set binding; registry-backed Storage lifecycle; generic push; no private keys on server; append-only event/dedupe rules.

**Residual risk:** metadata visibility, denial of service, rollback attempts that require client detection, and operator-controlled availability. Operator-only append-only history is not independent key transparency.

### 4.2 Malicious conversation participant

**Capabilities:** send malformed ciphertext, replay messages, forge typing/action payloads, attempt cross-conversation reuse, add/remove members if authorized, export/screenshots after decryption.

**Required mitigations:** authenticated envelopes, membership/epoch signatures, action audience binding, typing sender authority, local search, no recipient-copy erasure promise.

**Residual risk:** plaintext after authorized decryption; social engineering; metadata visible to participants.

### 4.3 Stolen unlocked device

**Capabilities:** read decrypted UI, access app process/memory, use active sessions, export visible content.

**Required mitigations:** platform lock, vault access policy, owner revoke, session/device revocation, local owner isolation, generic lock-screen previews.

**Residual risk:** content already decrypted or visible; E2EE cannot protect plaintext while the device is unlocked and compromised.

### 4.4 Lost locked device / offline device

**Capabilities:** attacker may attempt offline extraction, reboot before first unlock, or reuse push token/session material.

**Required mitigations:** protected key storage, fail-closed locked state, device revocation, push unregister, cleanup retry, no plaintext fallback.

**Residual risk:** platform/hardware extraction limits; already issued JWT expiry boundaries; offline revocation delay.

### 4.5 Rollback/replay attacker

**Capabilities:** replay old directory key, backup generation, group distribution, message envelope, pairing request, or Storage object reference.

**Required mitigations:** monotonic generations/checkpoints, canonical event IDs, backup head pinning, pairing nonce/expiry, registry state machine, duplicate receive commit rules.

**Residual risk:** first-use trust without prior checkpoint; all-device loss without recovery material.

### 4.6 Network attacker / provider observer

**Capabilities:** observe TLS metadata, push provider metadata, external link/map requests, timing/sizes.

**Required mitigations:** TLS, generic push, link-preview consent/default, location privacy policy, metadata disclosure.

**Residual risk:** network timing, IP/account correlation, provider metadata.

### 4.7 Malicious client update / supply-chain actor

**Capabilities:** introduce weakened crypto, plaintext logging, copied NSE state, dependency license/maintenance risk.

**Required mitigations:** ADRs, dependency/license inventory, manual release evidence, SBOM/notice, no hidden automation, code review of trust boundaries.

**Residual risk:** owner manual validation is not independent audit unless P00-018 requires one.

## 5. Explicit non-goals

- E2EE does not hide all metadata from Supabase/providers.
- Delete-for-everyone does not guarantee forensic erasure of recipient copies.
- Account deletion does not erase other participants' retained plaintext exports/screenshots.
- Auth login is not cryptographic device approval.
- Auth logout is not historical key erasure.
- A QR scan alone is not physical identity verification unless the approval ceremony is completed.
- Sender Keys alone is not Signal's private group system or MLS.
- Operator-controlled append-only key history is not independent key transparency.
- Manual owner testing is not an independent security audit.

## 6. Current-state vs target-state summary

| Area | Current audited state | Option B target |
| --- | --- | --- |
| DM protocol | Static identity-based sealed content; no professional FS/PCS | Maintained Signal Protocol DM adapter |
| Group protocol | Static epoch key distribution | Authenticated sender chains with membership/epoch rotation |
| Identity | Shared account key/linking model | Per-device identity and explicit approval/revocation |
| Local secrets | Plaintext sensitive persistence identified | Platform vault + encrypted records + fail-closed owner lifecycle |
| Storage lifecycle | Partial orphan predicate and direct SQL deletion risk | Registry + Storage API worker + contained legacy sweep |
| Push | Rich preview paths exist | Generic remote push for new suite; no copied ratchet state in NSE |
| Recovery | Backup/linking validation gaps | Versioned backup, pair validation, pending activation, no private-key-copy linking |
| Assurance | No CI; owner requested manual-only | Atomic owner evidence gates; no CI/CD |

## 7. Security requirements and validation

Security requirement IDs are frozen in `docs/security/e2ee-security-requirements.md`. Each requirement maps to roadmap tasks and owner manual gates. A requirement is not closed by source inspection alone.
