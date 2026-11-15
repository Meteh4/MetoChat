# MetoChat E2EE threat model

- **Roadmap task:** P00-020
- **Date:** 2026-11-08
- **Status:** Baseline threat model for the owner-selected MLS target (OpenMLS 0.9.2, P00-010); owner decisions and manual validation remain pending. Nothing described here is implemented.
- **Related:** `MetoChat_E2EE_Remediation_Roadmap.md`, ADR 0064, ADR 0074, `docs/security/e2ee-security-requirements.md`

## 1. Scope

This model covers MetoChat's Android/iOS clients, optional desktop scope, Supabase Auth/Postgres/Realtime/Storage/Edge Functions, push providers, local persistence, notifications, widgets/extensions, recovery, and media lifecycle. It distinguishes the current audited implementation from the selected MLS target. In the target, every conversation (including a DM) is an MLS group and every approved device is a leaf; Supabase acts as the Delivery Service, not the Authentication Service.

The model does not certify the live deployed Supabase environment. Live migration/function drift, cron state, Storage behavior, and device results require owner manual evidence.

## 2. Protected assets

| Asset | Confidentiality | Integrity/authenticity | Availability | Notes |
| --- | --- | --- | --- | --- |
| Message plaintext and sealed content shape | High | High | Medium | Includes text, captions, location, poll content, reply snapshots, and media keys inside sealed payloads. |
| Device private identity keys | Critical | Critical | High | Must not be shared account-wide in the new protocol. |
| MLS group state, epoch secrets, and out-of-order keys | Critical | Critical | High | OpenMLS treats its storage provider as trusted, so stored state must be encrypted and integrity-protected; no copied NSE state. |
| Ratchet tree, leaf private keys, and pending/staged commits | Critical | Critical | High | Removed/revoked leaves must not derive future epoch secrets; a lost update path can strand a member. |
| KeyPackages and their private init keys | High | Critical | High | Single-use claim, expiry, replenishment, and an explicit last-resort policy are required. |
| Recovery secret and backup plaintext | Critical | Critical | Medium | Identity recovery and history access are separate. |
| Attachment content keys and ciphertext objects | High | High | Medium | Registry references must prevent accidental deletion. |
| Local drafts/outbox plaintext | High | High | Medium | Must be protected before durable persistence. |
| Verification decisions and key-history checkpoints | Medium | Critical | Medium | Silent trust changes are a security failure. |
| Push tokens and device bindings | Medium | High | Medium | Token possession alone must not move a registration. |
| Metadata: membership, leaf identity, timing, sizes, routing | Low/medium | Medium | Medium | MLS does not hide membership or timing from the Delivery Service; must be disclosed. |

## 3. Trust boundaries

1. **User device ↔ platform OS:** Keystore/Keychain, filesystem, extensions, widgets, backup, lock screen.
2. **App process ↔ extension process:** NSE/Share/Widget must not receive copied MLS group state, leaf private keys, or KeyPackage private keys by accident.
3. **Client ↔ Supabase API:** Auth JWT, RLS, RPC grants, Storage policies, Realtime authorization.
4. **Supabase operator ↔ stored data (Delivery Service):** Operator can see metadata and ciphertext, reorder or withhold commits/Welcomes, and show different histories to different leaves (split view) unless client checks detect it. Ordering authority is not identity authority.
5. **Client ↔ push provider:** APNs/FCM see push metadata and payload; generic payload is required for the first new-suite release.
6. **Client ↔ external link/map services:** URL/IP/location leakage is outside message E2EE unless explicitly controlled.
7. **Sender leaf ↔ recipient leaves:** Participant may be malicious; messages must be bound to group, epoch, sender leaf, and application context, and membership changes must be authenticated commits with validated credentials.
8. **Current active state ↔ historical state:** Backup/restore/linking/history transfer can reintroduce old trust or plaintext access if not validated.
9. **Application ↔ Rust MLS core (FFI):** Untrusted bytes cross into native code; panics, oversized input, and secret copies in managed memory are MetoChat's responsibility, not the library's.
10. **Client ↔ MLS storage provider:** OpenMLS loads persisted state as trusted. A tampered or plaintext store defeats the protocol regardless of correct cryptography.

## 4. Attacker capabilities and scenarios

### 4.1 Malicious or compromised Supabase operator/server

**Capabilities:** read/write database rows visible to backend, observe metadata, return altered directory responses, replay old ciphertext/backups, attempt Storage deletion, manipulate push routing, inspect Edge Function logs.

**Required mitigations:** MLS message authentication and AAD context binding; validated leaf credentials; key-history checkpoints; atomic single-use KeyPackage claim; authenticated commit membership; authoritative per-group commit ordering plus client fork detection; registry-backed Storage lifecycle; generic push; no private keys on server; append-only event/dedupe rules.

**Residual risk:** metadata visibility, denial of service, commit withholding/reordering, split-view attempts that require client detection, and operator-controlled availability. Operator-only append-only history is not independent key transparency.

### 4.2 Malicious conversation participant

**Capabilities:** send malformed ciphertext, replay messages, forge typing/action payloads, attempt cross-conversation reuse, add/remove members if authorized, export/screenshots after decryption.

**Required mitigations:** MLS message authentication, credential-validated commits, application-level proposal authorization policy, action audience binding, typing sender authority, local search, no recipient-copy erasure promise.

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

**Capabilities:** replay old directory key, backup generation, commit/Welcome, message envelope, pairing request, or Storage object reference.

**Required mitigations:** monotonic generations/checkpoints, canonical event IDs, epoch/commit dedupe, Welcome-after-commit ordering, backup head pinning, pairing nonce/expiry, registry state machine, duplicate receive commit rules.

**Residual risk:** first-use trust without prior checkpoint; all-device loss without recovery material.

### 4.6 Network attacker / provider observer

**Capabilities:** observe TLS metadata, push provider metadata, external link/map requests, timing/sizes.

**Required mitigations:** TLS, generic push, link-preview consent/default, location privacy policy, metadata disclosure.

**Residual risk:** network timing, IP/account correlation, provider metadata.

### 4.8 Delivery Service ordering / fork attacker

**Capabilities:** accept conflicting commits for the same epoch, deliver a Welcome before its commit, withhold commits from one leaf, or present divergent histories to different leaves.

**Required mitigations:** one authoritative per-group commit sequence with unique group/epoch constraints; Welcome only after commit acceptance; client comparison of local epoch/confirmation state against the commit log; bounded authorized fork recovery.

**Residual risk:** a Delivery Service can always deny service and can withhold information indefinitely. Client-side detection surfaces divergence but cannot force delivery.

### 4.7 Malicious client update / supply-chain actor

**Capabilities:** introduce weakened crypto, enable key-logging debug features or draft crypto, plaintext logging, copied NSE state, FFI memory-safety defects, dependency license/maintenance risk.

**Required mitigations:** ADRs, pinned versions with an explicit feature-flag allowlist, dependency/license inventory, FFI panic/zeroization review, manual release evidence, SBOM/notice, no hidden automation, code review of trust boundaries.

**Residual risk:** owner manual validation is not independent audit unless P00-018 requires one.

## 5. Explicit non-goals

- E2EE does not hide all metadata from Supabase/providers.
- Delete-for-everyone does not guarantee forensic erasure of recipient copies.
- Account deletion does not erase other participants' retained plaintext exports/screenshots.
- Auth login is not cryptographic device approval.
- Auth logout is not historical key erasure.
- A QR scan alone is not physical identity verification unless the approval ceremony is completed.
- MLS does not hide group membership, leaf identity, or message timing from the Delivery Service.
- Selecting an MLS library is not an audit of MetoChat's FFI boundary, storage provider, credential policy, or commit ordering.
- Forward secrecy and post-compromise security are different properties; neither follows from a successful chat.
- Operator-controlled append-only key history is not independent key transparency.
- Manual owner testing is not an independent security audit. No independent review is planned (P00-018, owner decision 2026-11-08), and that absence must be disclosed wherever security is described.
- A privately redefined security term is still a claim: wording is governed by `product-claims-policy.md` (P00-017), and no claim may be published before its evidence gate passes.

## 6. Current-state vs target-state summary

| Area | Current audited state | MLS target |
| --- | --- | --- |
| DM protocol | Static identity-based sealed content; no professional FS/PCS | MLS group whose leaves are the two accounts' approved devices |
| Group protocol | Static epoch key distribution | MLS proposal/commit lifecycle with epoch key schedule and credential validation |
| Identity | Shared account key/linking model | Per-device leaf credential/signature key with explicit approval/revocation |
| Local secrets | Plaintext sensitive persistence identified | Platform vault + encrypted records + fail-closed owner lifecycle |
| Storage lifecycle | Partial orphan predicate and direct SQL deletion risk | Registry + Storage API worker + contained legacy sweep |
| Push | Rich preview paths exist | Generic remote push; no copied MLS group state in NSE |
| Recovery | Backup/linking validation gaps | Versioned backup, pair validation, new leaf via Add/Welcome or external commit, no group-state cloning |
| Assurance | No CI; owner requested manual-only | Atomic owner evidence gates; no CI/CD |

## 7. Security requirements and validation

Security requirement IDs are listed in `docs/security/e2ee-security-requirements.md`, including the MLS-specific SR-36…SR-41 added on 2026-11-08. Each requirement maps to roadmap tasks and owner manual gates. A requirement is not closed by source inspection alone.
