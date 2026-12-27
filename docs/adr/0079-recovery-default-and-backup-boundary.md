# ADR 0079: Recovery default and the history-backup product boundary

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.

- **Status:** Accepted, 2026-11-08. The owner directed that the recovery default follow WhatsApp's approach ("recovery default konusunda WhatsApp inisiyatif alınabilir"). This record adopts the parts of that approach that survive contact with this project's infrastructure and explicitly refuses the parts that do not. No code, schema, or dependency has been added by this record.
- **Date:** 2026-11-08
- **Owners:** protocol-engineer, backend-lead, mobile-lead
- **Depends on:** ADR 0064 (OpenMLS 0.9.2), ADR 0066 (local vault), ADR 0077 (AS/DS split)
- **Constrains:** ADR 0072 (recovery, linking, history transfer), which is still to be drafted under P08-001. This ADR fixes the product boundary; ADR 0072 must design within it.
- **Related requirements:** SR-25, SR-26, SR-27, SR-42

## Purpose

P00-016 asks for a recovery default that distinguishes **identity recovery**, **history access**, and **all-device loss**. The owner chose WhatsApp as the reference model. WhatsApp is a reasonable reference: it is the largest deployed E2EE backup system and its design has been publicly documented, audited by NCC Group, and analysed in the academic literature.

It is also a system built on an HSM fleet replicated across five datacenters. MetoChat has one Supabase project and one owner. Copying the user-visible shape is sensible; copying the trust assumptions would be a false claim. This ADR separates the two.

## 1. What WhatsApp actually does (verified 2026-11-08)

| Property | WhatsApp behaviour | Source |
| --- | --- | --- |
| Default state | E2EE backup is **opt-in and off by default**. Ordinary iCloud/Google Drive backups are not covered by WhatsApp's E2EE. | WhatsApp Help Center, corroborated by independent guides |
| Backup key | A random **256-bit (32-byte)** key `K` generated on the client, never transmitted in the clear | Security of End-To-End Encrypted Backups whitepaper |
| Unlock route A | A **64-character hexadecimal** encoding of `K`, held by the user. **Never sent to the vault.** | Engineering blog + whitepaper |
| Unlock route B | A **password**. `K` is wrapped and stored in the HSM-based Backup Key Vault; OPAQUE proves password knowledge without revealing it. | Whitepaper; NCC Group report E001000M |
| Brute-force bound | The HSM counters wrong attempts and **buries the key after 10** consecutive failures | NCC Group report |
| Reset | WhatsApp **cannot** reset the secret or recover the backup. With a still-authorized device and device authentication, the user can change it. | Help Center |
| Scope | E2EE backup creation is supported on the **primary device** only | Whitepaper |
| Newer route | Since 2025-10-30, a **passkey** (WebAuthn PRF) is offered and is now the option presented first when enabling | WhatsApp announcement; independent coverage |

Two findings from the public review matter more than the marketing:

- **NCC Group (2021)** found a 512-bit RSA signing key, missing Unicode normalization on the password, weak password complexity rules, and trust-on-first-use at registration. All were fixed; registration trust was replaced by **HSM fleet public keys pinned into the shipped app**.
- **"Security Analysis of the WhatsApp End-to-End Encrypted Backup Protocol" (IACR eprint 2023/843)** shows a corrupted server can obtain **ten password guesses per initialization**, not ten per account, by suppressing messages so the client re-initializes. The advertised bound is weaker than it reads.

The second finding is the reason this ADR does not treat "ten attempts" as a property to be reproduced in software.

## 2. What is adopted, and what is refused

| WhatsApp element | MetoChat decision |
| --- | --- |
| History backup is a **separate product** from account/identity recovery | **Adopted.** This is the core of the decision. |
| Random 32-byte key generated on the device | **Adopted.** |
| User-held 64-hex-character recovery key, never uploaded | **Adopted as the default and only unlock route in the first release.** |
| E2EE backup is opt-in | **Adopted**, with the stricter divergence in §3. |
| Secret cannot be reset by the operator; can be changed from an authorized device | **Adopted.** |
| Backup created only by a device that holds the data | **Adopted**, generalized to leaves in §5. |
| Password route backed by an HSM + OPAQUE + attempt counter | **Refused for now.** No HSM exists here. Deferred to P08-066. |
| Passkey / WebAuthn-PRF route | **Refused for now.** Deferred to P08-067. |
| Any claim of parity with WhatsApp's backup security | **Refused.** See §6. |

## 3. Decision

### 3.1 Two products, not one

**Identity recovery** means activating a **new MLS leaf** for the account. It never restores, copies, or reconstructs a previous device's private identity key or leaf key. This is already required by SR-02 and SR-26; the recovery design must not become a way around them.

**History access** means decrypting a separately encrypted history package. It is its own opt-in product with its own lifetime, its own consent, and its own loss consequences.

Consequences that the UI must state separately:

| Situation | Account | History |
| --- | --- | --- |
| New device, an existing device approves it | Recovered (new leaf) | Only if a history package exists and its secret is available |
| All devices lost, Recovery Secret held | Recovered (new leaf, via recovery authority + account authentication) | Only if a history backup was created before the loss |
| All devices lost, no Recovery Secret | **Not recoverable** | **Not recoverable** |
| Recovery Secret held, no backup ever created | Recovered | **Not recoverable** — there is nothing to decrypt |

The last row is the one products usually hide. A recovery secret is not a backup.

### 3.2 One user-held secret, two domain-separated uses

Generate one **Recovery Secret**: 32 uniformly random bytes from the platform CSPRNG, displayed as **64 hexadecimal characters** with a checksum, in the same shape WhatsApp users already recognize. It is shown to the owner, never uploaded, never logged, and never placed in a crash report or analytics event.

Two keys are derived from it with HKDF-SHA256 under distinct `info` labels:

- `MetoChat/recovery-authority/v1` — authorizes activating a new leaf when no existing device survives.
- `MetoChat/history-backup-wrap/v1` — wraps the history package key.

Domain separation means neither derived key reveals the other. It does **not** hide the fact that the master secret grants both; that blast radius is disclosed in §6.

**The recovery-authority key is never sufficient on its own.** Activating a leaf still requires authenticated account access (ADR 0077: Supabase is the DS, and the client enforces the AS). A stolen Recovery Secret without account access does not add a device.

A high-entropy secret is not a UX nicety here, it is the load-bearing element: without an HSM attempt counter, **entropy is the only defence against offline guessing**. That is precisely why the random-key route is the default and the password route is not.

### 3.3 Opt-in, and "off" means no backup — never a plaintext backup

History backup is **off by default**, matching WhatsApp. The divergence is deliberate and stricter:

> In WhatsApp, turning E2EE backup off leaves an **unencrypted** backup in iCloud or Google Drive. In MetoChat, turning it off means **no backup exists**. There is no plaintext-cloud path, no "basic" mode, and no unencrypted export offered as a convenience fallback.

This follows the same rule as the desktop vault decision (ADR 0066 §8a): a silent weaker mode is worse than an absent feature. Enabling backup must state, before consent, that losing the Recovery Secret means the history cannot be recovered by anyone, including the operator.

### 3.4 Rotation from an authorized device

Following WhatsApp's behaviour: a device that is already active and holds the plaintext history in its local vault may **rotate the Recovery Secret and re-wrap the current backup head without knowing the old secret**, because it already holds the key material locally. This is not a recovery path — it is unavailable to a device that has lost access.

Rotation re-wraps the current head. Superseded generations are handled by the normal retention rules and are not silently kept readable under a retired secret. Rollback protection remains as specified in P08-007/P08-008/P08-017.

## 4. Why the password route is refused rather than approximated

The existing repository already contains a password-wrapped backup: `key_backups` holds a bundle sealed with PBKDF2-SHA256(600 000) + AES-256-GCM, and `BackupKeysUseCase` requires a 12-character minimum. Its own source comment states the problem correctly — anyone holding a copy of the row can attack the password **offline**, where the iteration count stops being a rate limit and becomes the only defence.

That is an honest design for what it is. It is **not** WhatsApp's design, and it must not be described as one. Specific rejections:

| Proposal | Why it is rejected |
| --- | --- |
| Supabase Vault as the "key vault" | Vault uses pgsodium Transparent Column Encryption. Keys live outside SQL, but the **operator and service role can decrypt**. It provides no attempt counter and no zero-knowledge property. It is at-rest encryption, not an HSM. |
| OPAQUE implemented in an Edge Function | OPAQUE's resistance to offline dictionary attack depends on the server's OPRF seed staying secret. In a normal server process, a compromise leaks the seed and enables offline guessing — the exact class of issue NCC Group documented. Deploying the protocol without the hardware would produce the appearance of the guarantee, not the guarantee. |
| A software attempt counter in Postgres | Counts attempts by honest clients. An attacker with the ciphertext does not ask the database. |
| Porting WhatsApp's "10 attempts" wording | Even in WhatsApp, eprint 2023/843 shows the bound is per initialization against a corrupted server. Reproducing the sentence without the fleet would be an overclaim twice over. |

A password route may be added later (P08-066) only with a design that states its real offline-guessing bound. It must not be built implicitly by reusing the legacy `key_backups` path.

**Legacy boundary:** the current `BackupKeysUseCase` / `RestoreKeysUseCase` pair exports and re-imports a **private identity key bundle** and treats a non-blank public key as activation. That is the ADR 0048 shared-key model. Under this decision it cannot become the new mechanism: it conflicts with SR-02/SR-26 and with P08-009. It stays legacy-decrypt-only under P08-023, and activation is redefined by P08-018…P08-022.

## 5. Backup creation is bound to a device that holds the plaintext

WhatsApp restricts E2EE backup creation to the primary device. The MLS generalization is not "primary" but **capable**: only a leaf that actually holds the decrypted history may create a history package. A leaf added yesterday cannot back up epochs it never received, and must not emit a package that implies completeness.

A history package therefore carries the message and group generations it actually covers (P08-036), and import surfaces gaps rather than presenting a continuous history. This interacts with the bounded past-epoch retention in ADR 0078 §2: a backup preserves **plaintext access** beyond the point where MLS epoch secrets were deleted. That is a real reduction of forward secrecy for backed-up content and must be labelled as such (P08-044), consistent with the media-FS asymmetry already recorded in SR-19.

## 6. Residual risks and forbidden claims

- **No HSM, no attempt counter, no lockout.** Protection against a stolen backup rests on the 256-bit secret's entropy alone.
- **One secret, two capabilities.** Possession of the Recovery Secret plus account access grants both device activation and history. Domain separation limits derived-key leakage, not master-secret blast radius.
- **No operator reset.** Support cannot recover history. This must be said before consent, not in a FAQ.
- **Backup weakens FS for the content it contains**, by design and by consent (§5).
- **No parity claim.** The product must not say it works "like WhatsApp" or is "as secure as WhatsApp". It adopts a product shape, not an HSM fleet, not an audit, and not that scale of operational review.
- **No audit claim.** WhatsApp's NCC Group assessment covers WhatsApp's implementation. It says nothing about MetoChat's.

The passkey deferral (P08-067) has its own recorded reason: WebAuthn PRF output is bound to the credential, so deleting the passkey destroys the ability to derive the key. The WebAuthn L3 co-editor has publicly warned against using PRF as a non-replaceable encryption key, and WhatsApp users have reported exactly this lockout after the 2025 rollout. Platform support is also uneven relative to this project's `minSdk 24`. If adopted later, it must use envelope encryption with multiple independent wraps so no single authenticator is a point of total loss.

## 7. What this ADR does not decide

The concrete history-transfer mechanism (P08-035), the backup wire format and KDF parameter set (P08-058/P08-059), the pairing ceremony (ADR 0072 / P08-025…P08-034), and the deferred password and passkey routes (P08-066/P08-067). It also approves no implementation: M00 and the phase gates come first.

## 8. Manual acceptance

P08-068 (backup off produces no server-side backup and no plaintext path exists) and P08-069 (rotation from an authorized device). All-device-loss behaviour is covered by P08-056. None of these has been performed; this ADR records a decision, not a test result.
