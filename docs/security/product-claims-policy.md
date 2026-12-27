# Product claims and residual-metadata disclosure policy


> **Method correction, 2026-11-09:** References below to the project S3-compatible listing or S3
> diff as an independent/authoritative physical-backend inventory are superseded. Upstream Storage
> source routes S3 listing through a database listing; the deployed version is not established.
> The old P00-092 procedure must not be run or used to infer physical erasure or recoverability.
> A documented independent method is needed; until then physical status remains Unknown. See the
> STOP notice in `docs/qa/storage-orphan-reconciliation-runbook.md`.

- **Roadmap task:** P00-017 (owner decision, decided 2026-11-08); **updated 2026-12-27 under
  [ADR 0087](../../docs/adr/0087-remove-e2ee-plaintext-messaging.md)** — end-to-end encryption was
  removed from the app, so this policy now governs plaintext-era claims.
- **Date:** 2026-11-08; plaintext revision 2026-12-27
- **Status:** Approved policy. This document defines what the product may say. In the plaintext
  era its centre of gravity is §5: encryption claims are prohibited because there is no
  encryption to claim.
- **Related requirement:** SR-35 (primary), SR-19, SR-22, SR-34, SR-42, SR-43
- **Companion documents:** `supabase-trust-boundary-matrix.md` (field-level leakage),
  `incident-retention-storage-loss.md` (INC-001), `incident-storage-erasure-failure.md` (INC-002)
- **Consumed by:** P09-014, P09-018…P09-022, P09-028, P09-047, P09-077


## 1. Why this is a policy and not a style preference

Security wording is a liability surface, not marketing copy. The clearest public precedent is **In re Zoom Video Communications (FTC, 2020)**. Zoom advertised "end-to-end AES 256-bit encryption". The FTC's complaint was not that Zoom lacked encryption — it was that:

1. Zoom **held keys** that could access meeting content, so "end-to-end" did not mean what consumers reasonably understand it to mean;
2. the actual level was **lower than advertised** (128-bit in part, not 256-bit);
3. recordings advertised as encrypted immediately after a meeting were stored **unencrypted for up to 60 days**.

Zoom's public defence — that by "end-to-end" it meant "encrypted from Zoom endpoint to Zoom endpoint" — did not survive. The settlement barred misrepresentations about privacy and security and imposed a security programme with **independent third-party assessments every two years for twenty years**.

The lesson for this project is narrow and practical: **a privately redefined security term is still a deceptive claim.** "End-to-end encrypted", "secure", "private", and "deleted" all have ordinary meanings that the implementation must actually satisfy.

In August 2025 the FTC also warned companies that **weakening a represented security measure** — including in response to foreign legal demands — may itself be deceptive under Section 5. A claim, once made, constrains future behaviour.

> **Jurisdiction caveat.** The precedent above is US enforcement. The project owner is based in Türkiye, and KVKK, GDPR, and other regimes may apply depending on where the app is offered. This document is engineering guidance, **not legal advice**, and does not determine which law applies. P09-078 records that as an owner decision. The engineering rule — claims must match the shipped behaviour — holds regardless of jurisdiction.

## 2. The gating rule

> **No public claim ships before the evidence that substantiates it exists.**

Every row in §3 carries an evidence gate. Until this project has passed that gate with recorded owner evidence, the claim may appear **only** in planning documents marked as a target, never in the README feature list, store listing, onboarding, or a security screen.

This is stricter than "be accurate". A design that is correct on paper but unvalidated on a device is still an unsupported claim. For end-to-end encryption there is today no implementation for a gate to pass at all (ADR 0087), so §3 permits only the factual plaintext claims listed there, each with its required accompaniment. Anything stronger needs a new ADR, an implementation, and a new evidence gate recorded here first.

## 3. Permitted claims (plaintext era)

These are the strongest security-adjacent wordings the product may use today. Each must carry its
required accompaniment wherever it appears; a permitted claim never licenses dropping the
accompaniment.

| Claim (maximum wording) | Must be accompanied by |
| --- | --- |
| "End-to-end encrypted" / "E2EE" / "encrypted messages" (any affirmative form) | **No implementation exists.** E2EE/MLS was removed (ADR 0087); content is stored plaintext server-side. The negated form in the §6a disclosure is mandatory, not a claim. |
| "Only you and the recipient can read your messages" / "only your devices can read…" | False by construction: the server stores the content and every signed-in device of the recipient syncs it. |
| "Zero-knowledge" (any form) | The server is a trusted content store, the opposite of zero-knowledge (ADR 0087). |
| "Messages are stored on MetoChat's servers and synced to your devices" | §4 in plain language: the server stores message content itself, readable by the operator and by anyone who gains database/Storage access |
| "MetoChat messages are not end-to-end encrypted" | The mandatory disclosure in §6a (README `## Security status`, store listing, onboarding, security screen) |
| "Notification previews show message text only when you turn previews on" | Push providers then see that preview text; with previews off notifications carry only the kind of message |
| "Deleting a message for everyone removes it from the server" | §5: recipient devices, exports and screenshots may still hold copies |

Wording may be translated or simplified. It may not be **strengthened**. "Unhackable",
"military-grade", "100% secure", "completely private", and "zero-knowledge" as an unqualified
app-wide adjective are prohibited regardless of evidence — and in the plaintext era "secure" or
"private" standing alone is an overclaim by itself.


## 4. Required disclosure: what the service can see

The following must be disclosed wherever the product describes its security, in plain language,
not only in a policy page. It follows `supabase-trust-boundary-matrix.md`'s current (plaintext)
section:

**The service stores and can read:**
- message content itself — text, poll questions/options and ballots, locations, link previews,
  reply references — because messages are stored server-side as plaintext (ADR 0087);
- attachment files and sticker media in Storage, and who can fetch them;
- everything it always saw as metadata: that an account exists, its identifiers and
  profile/social graph (friends, blocks, reports); which accounts and devices are in a
  conversation and when membership changed; when messages are sent and their approximate size;
  that an attachment exists, its size and type, and when it was accessed; device registrations
  and push tokens; network metadata such as IP addresses at the provider.

**Push providers (Apple/Google) additionally see** the notification's timing, size and target
device — and, when the user's "show previews" switch is on, the preview text and picture the
notification carries. With previews off they see kind-only wording ("Photo", "Voice message"),
which hides content but not existence.

**There is no "cannot see" list for content.** TLS encrypts the connection between device and
server; it does not hide content from the server. The local database on a device holds the same
plaintext, protected only by the device's own account/sandbox security.


## 5. Prohibited claims

| Prohibited | Why |
| --- | --- |
| "As secure as Signal" / "WhatsApp-level security" / any product equivalence | Different protocols, different metadata posture, different audit history — and unlike those products, MetoChat stores content plaintext (ADR 0087). |
| "Quantum-safe" / "post-quantum protected" | There is no content encryption to be quantum-safe: plaintext is stored, so a future computer is not the threat — today's server access is. |
| "Deleted for everyone means it is gone" | Recipient devices may hold plaintext, exports, screenshots, or OS notification copies (ADR 0080 §1). |
| "Your messages are never stored" | Plaintext messages are stored server-side until deleted (ADR 0087); that is how sync works. |
| "Independently audited" / "audited encryption" / "security reviewed" / "certified" | **MetoChat has not been independently audited and none is planned** — the owner decided this explicitly under P00-018 on 2026-11-08. The negated disclosure is mandatory (§6a); this prohibition is permanent under the current decision, not a temporary gate. |
| "Metadata-free" / "anonymous" / "no one can see who you talk to" | Contradicts §4 directly. |
| "We can recover your account if you lose your key" / any key-recovery wording | There are no message keys (ADR 0087); account access is by sign-in credentials only, and support still cannot read or restore history beyond what the server holds. |
| "Encrypted backups, like WhatsApp" / "your backup is encrypted" | There is no encrypted backup: history re-syncs as plaintext from the server, and the local database is plaintext on the device. |
| "Works on all platforms" while a platform is BLOCKED | Capability-gated per P09-001…P09-013; unsupported writers must not be implied compatible. |
| "Forward secret" / "forward secrecy" (any form) | No epoch secrets exist to rotate or delete (ADR 0087); a server-side copy persists until retention/deletion removes it. |
| "Deleting your account erases your data" / "we permanently delete your files" | **Verified gap, not a hypothetical.** INC-002: **three** live functions (`delete_account`, `reconcile_user_data_export_jobs`, `purge_expired_link_previews`) delete `storage.objects` rows via SQL while bypassing `storage.protect_delete`. A fourth, `retention_run`, did so until the owner deployed the safety guard on 2026-11-09 11:40 UTC; it is contained, but containment of retention did not touch the erasure paths (P00-112). Supabase documents that this **orphans** the physical object rather than removing it, so account deletion and DSAR cleanup remove access, not bytes. Unsubstantiated until P06 replaces the path and P00-092/P00-094 resolve the existing exposure. |
| "Independent key transparency" / a "transparency log" or "verifiable by third parties" claim about keys | There are no keys and no transparency log (ADR 0087). The 2026-11-16 option-A decision (ADR 0075) governed a key-history design that was removed with MLS; do not revive its wording for append-only server tables, which are operator-controlled and independently unverifiable. |

## 6. Existing repository wording that must change

Recorded here so the correction has a concrete target rather than a general instruction:

1. **`README.md`, notification feature bullet and Security status** — previously described a
   legacy E2EE suite locally decrypting notifications and a planned MLS migration. **Corrected
   2026-12-27 under ADR 0087:** the bullet now states that previews come from the stored plaintext
   message when the switch is on, and Security status opens with the not-end-to-end-encrypted
   disclosure. Any store listing or screenshot caption must match.
2. **The log claim** — the old bullet asserted plaintext "is never logged" as established. In the
   plaintext era the honest statement is narrower: message text must not be logged (PROJECT_RULES
   §13), and whether it reaches logs has **not** been independently reviewed. Do not strengthen
   either direction without evidence.
3. **Store listings and onboarding**, when written, inherit this policy and may not exceed §3.
   In particular they may not import E2EE vocabulary from competitor listings.
4. **Account-deletion UI and `deleteAccount` KDoc** — asserted that photos, voice notes, and
   stickers are "permanently deleted". INC-002 falsified this: `delete_account` removes catalog
   rows, which orphans the physical files. **Corrected under P09-079** (2026-11-09); the strings
   now disclose that uploaded files may remain in server storage. ADR 0036 carries a correction
   notice (ADR 0087). Do not restore the stronger wording until the storage-erasure path is
   re-verified live under the attachment registry and a new §3-gated claim is recorded.


## 6a. Mandatory disclosure (plaintext era, ADR 0087)

Wherever the product describes its security — README security section, store listing, onboarding,
and the security screen — it must state plainly, in this order of substance:

1. **MetoChat messages are not end-to-end encrypted**; message content is stored on the server
   as plaintext and synced to the user's devices, so the operator (or anyone who gains
   server/database access) can read it. TLS protects the connection, not the content.
2. **MetoChat has not been independently audited.** It is tested manually by the project owner
   against a documented scope; do not rely on it where a design flaw could put the user at risk.

Burying this only in a policy page does not satisfy the requirement, because the absence of
encryption is material to the same decision the security description informs.

What this decision does **not** change:
- §5's prohibitions still apply in full, now including every affirmative encryption claim;
- a future decision to add E2EE must pass through a new ADR and evidence gates before any
  wording here changes — the disclosure is removed only when the implementation exists;
- manual owner testing is still not an independent audit (ADR 0074).


## 6b. Enforcement (P09-080, added 2026-11-09; plaintext rules added 2026-12-27 under ADR 0087)

This policy was previously advisory: P09-022 and P09-079 corrected specific wording by hand, and
nothing prevented it from drifting back. `tools/verify-product-claims.py` now checks it:

The first form checks all `strings.xml` locales plus the README; the second prints the rule table; the third
runs the tool's own unit tests. The block has **no comments on purpose** — interactive zsh treats a pasted `#`
as an argument, not a comment (see AUDIT-080).

```bash
python3 tools/verify-product-claims.py
python3 tools/verify-product-claims.py --list-rules
python3 -m unittest discover -s tools -p 'test_verify_product_claims.py'
```

Coverage: the §5 families (including the plaintext-era encryption rules), over every
`strings.xml` locale (including `values-tr`) plus `README.md`. It also **requires** both §6a
disclosures in the README `## Security status` section — *not end-to-end encrypted* with the
stored-plaintext consequence, and *not independently audited*. An affirmative encryption or audit
claim does not satisfy either requirement.

Three behaviours are deliberate, each regression-tested:

- **XML comments are not claims.** The P09-079 guard-rail comment in the profile strings literally
  contains *"permanently deleted"*. Only element text is scanned, so the comment that exists to
  prevent the violation is not reported as one.
- **Mandated negations are not violations.** "messages are **not** end-to-end encrypted",
  "has **not** been independently audited" and "does **not** erase uploaded files" are required
  disclosures. English negation is checked before the phrase; Turkish copular negation follows it
  ("kuantum güvenli **değildir**"), and morphological negation is a distinct word
  ("denetlenmemiştir"). Both directions were found by probe.
- **Account deletion is not file erasure.** Deleting the account row really is permanent, so
  "permanently delete your account" passes; the file-erasure rules require a file noun in the same
  sentence. INC-002 falsified the *file* claim, not the account one.

**Limits, stated plainly.** This matches known phrasings in English and Turkish. A paraphrased or
new-language overclaim will pass. A green run means *no known prohibited phrasing was found* — never
*the claims are accurate*. Human review under P09-047 is still required, and §3's accompaniment
rules are untouched. No CI job and no build dependency were added.


## 6c. INC-001 media loss — notification deferred (P00-090, owner, 2026-11-09)

**Decision: deferred, not declined.** The owner elected to establish the scope of the loss before
deciding whether to notify affected users. Notification is therefore **neither approved nor declined**,
and P00-090 remains open.

**Rationale, as chosen by the owner.** `retention_run_log` records counts only — 72 deletions across
16 completed runs — and no object paths, so it is not currently possible to say *which* media was lost
or *whose* it was. Whether the bytes survived is Unknown: SQL deletion of `storage.objects` rows
orphans the physical object rather than destroying it (INC-002), so recovery is plausible but unproven.
A notice that can state neither what was lost nor whether it can be restored would alarm users without
informing them. The owner judged that establishing scope first produces a more useful disclosure.

**Named unblock:** **P00-092**, the read-only S3-protocol orphan inventory
(`docs/qa/storage-orphan-reconciliation-runbook.md`). It establishes per-bucket whether backend bytes
still exist for catalog rows that are gone. **P00-093** (restore catalog rows for surviving bytes)
consumes the same output, so one procedure answers both.

**This is a deferral with a named unblock, not an indefinite silence.** If P00-092 shows the bytes are
gone, the loss is permanent and the notification question must be revisited on that basis; if it shows
they survived and P00-093 restores them, the disclosure changes character. Either outcome returns to
P00-090 rather than leaving it parked.

### The "meanwhile" half — answered

P00-090 also asks whether any public claim must be corrected while the decision waits. A static sweep
of every user-facing `strings.xml` (all feature modules, `core/`, `composeApp/`) found **no promise of
media durability, retention period, or backup**. The only retention-adjacent string is
`storage_empty_body`, which describes where downloaded files are kept on the device, not a
server-side durability guarantee. So **no live claim requires correction** during the deferral.

That is a narrow finding, not an all-clear:
- §5 already prohibits the account-deletion and file-erasure claims, and that prohibition is unaffected.
- The §6a assurance disclosure still applies wherever security is described.
- The sweep is static text matching. It covers repository strings, **not** the store listing, website,
  or onboarding copy held outside this repo; those remain the owner's to check.

**No claim of recovery is made.** Containment (INC-001 §6) stopped further loss; it did not undo the 72
deletions, and this section does not imply otherwise.

**Update (ADR 0087, 2026-12-27):** the mechanism that produced this loss — E2EE media that never
registered attachment rows, so the retention sweep read live objects as orphans — was removed
together with E2EE. The attachment registry (ADR 0070's plaintext-era implementation,
`2027011812xx` migrations) is the replacement mechanism, and `retention_run` no longer sweeps
Storage objects by SQL catalogue diff. What does **not** change: the 72 deletions are still
unaccounted object-by-object, physical-byte survival is still Unknown by the method correction at
the top of this document, and the notification question (P00-090) stays deferred until scope is
established live. Do not cite the registry as proof the historical loss was recovered.

## 7. Change control

- A new claim requires a new row with an evidence gate; it may not be added by editing marketing copy alone.
- Weakening a shipped behaviour that a published claim depends on requires updating the claim **before or with** the change, not after.
- P09-077 maintains the mapping from each published claim to its recorded evidence identifier.
- This policy approves wording rules. It validates nothing, deploys nothing, and checks no owner task.
