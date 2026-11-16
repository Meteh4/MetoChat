# Product claims and residual-metadata disclosure policy


> **Method correction, 2026-11-09:** References below to the project S3-compatible listing or S3
> diff as an independent/authoritative physical-backend inventory are superseded. Upstream Storage
> source routes S3 listing through a database listing; the deployed version is not established.
> The old P00-092 procedure must not be run or used to infer physical erasure or recoverability.
> A documented independent method is needed; until then physical status remains Unknown. See the
> STOP notice in `docs/qa/storage-orphan-reconciliation-runbook.md`.

- **Roadmap task:** P00-017 (owner decision, decided 2026-11-08)
- **Date:** 2026-11-08
- **Status:** Approved policy. This document defines what the product may say. It does **not** assert that any listed claim is currently true — every claim is gated on the evidence column, and no M-gate has been passed.
- **Related requirement:** SR-35 (primary), SR-19, SR-22, SR-34, SR-42, SR-43
- **Companion documents:** `supabase-trust-boundary-matrix.md` (field-level leakage), `e2ee-threat-model.md` §5 (non-goals), `e2ee-security-requirements.md`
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

This is stricter than "be accurate". A design that is correct on paper but unvalidated on a device is still an unsupported claim. The repository currently has **zero passed M-gates**, so as of this date **none of the §3 claims may be published**.

## 3. Permitted claims, each with its gate

| Claim (maximum wording) | Evidence gate | Must be accompanied by |
| --- | --- | --- |
| "Messages in this conversation are end-to-end encrypted" — **only** on a new-suite conversation whose capability gate is on | M03, M04, M09 | §4 metadata disclosure; per-conversation scope, not app-wide |
| "Only the devices in this conversation can read new messages" | M02, M04 | The device list must be visible and revocable; verification state shown honestly (P09-018) |
| "New messages stay unreadable to a device removed from the conversation" | M02, M04 | Epoch granularity; does not cover already-delivered messages or media (§5) |
| "Past messages become unreadable to a compromised device after secrets are deleted and a clean update round-trip" | M03, M04 | FS **and** PCS stated separately; bounded by ADR 0078 §2 retention |
| "Your backup is encrypted and we cannot open it" — only if history backup is enabled | M08 | Operator cannot reset it; losing the Recovery Secret loses the history (ADR 0079) |
| "Notifications for these conversations do not include message text" | M07 | New-suite scope only; legacy conversations differ (ADR 0080) |

Wording may be translated or simplified. It may not be **strengthened**. "Unhackable", "military-grade", "100% secure", "completely private", and "zero-knowledge" as an unqualified app-wide adjective are prohibited regardless of evidence.

## 4. Required residual-metadata disclosure

The following must be disclosed wherever the product makes an E2EE claim, in plain language, not only in a policy page. It is derived from `supabase-trust-boundary-matrix.md` and is not a new analysis:

**The service can still see:**
- that an account exists, its identifiers, and its profile/social graph (friends, blocks, reports);
- which accounts and **devices** are in a conversation, and when membership changed;
- **when** messages are sent and their approximate **size**, and which conversation they belong to;
- that an attachment exists, its size and type, and when it was accessed;
- device registrations, public keys, push tokens, and platform;
- network metadata such as IP addresses at the provider.

**The service cannot see:** message content, media content, or private keys — for new-suite conversations, subject to the gates in §3.

**Push providers (Apple/Google) additionally see** that a notification occurred, its timing, size, and target device. Generic payloads hide content, not existence (ADR 0080 §5).

Group membership, leaf identity, and message timing are **not** hidden from the Delivery Service. This is an MLS property (RFC 9750), not an implementation gap to be fixed later, and must never be implied otherwise.

## 5. Prohibited claims

| Prohibited | Why |
| --- | --- |
| "As secure as Signal" / "WhatsApp-level security" / any product equivalence | Different protocols, different metadata posture, different audit history. Adopting a product *shape* (ADR 0079) is not inheriting its assurance. |
| "Quantum-safe" / "post-quantum protected" | P00-051/052 chose classical-only. X25519 HPKE is retroactively breakable by a future cryptographically relevant quantum computer. |
| "Deleted for everyone means it is gone" | Recipient devices may hold plaintext, exports, screenshots, or OS notification copies (ADR 0080 §1). |
| "Your messages are never stored" | Ciphertext is stored; backed-up plaintext access persists by consent (ADR 0079 §5). |
| "Independently audited" / "audited encryption" / "security reviewed" / "certified" | OpenMLS has an upstream audit. **MetoChat's integration does not, and none is planned** — the owner decided this explicitly under P00-018 on 2026-11-08. This prohibition is permanent under the current decision, not a temporary gate. |
| "Metadata-free" / "anonymous" / "no one can see who you talk to" | Contradicts §4 directly. |
| "We can recover your account if you lose your key" | Contradicts ADR 0079. Support cannot recover history. |
| "Encrypted backups, like WhatsApp" | No HSM, no attempt counter, no parity (ADR 0079 §4/§6). |
| "Works on all platforms" while a platform is BLOCKED | Capability-gated per P09-001…P09-013; unsupported writers must not be implied compatible. |
| "Forward secret" applied to media without qualification | Media is not forward-secured by epoch deletion (SR-19, P06-065). |
| "Deleting your account erases your data" / "we permanently delete your files" | **Verified gap, not a hypothetical.** INC-002: **three** live functions (`delete_account`, `reconcile_user_data_export_jobs`, `purge_expired_link_previews`) delete `storage.objects` rows via SQL while bypassing `storage.protect_delete`. A fourth, `retention_run`, did so until the owner deployed the safety guard on 2026-11-09 11:40 UTC; it is contained, but containment of retention did not touch the erasure paths (P00-112). Supabase documents that this **orphans** the physical object rather than removing it, so account deletion and DSAR cleanup remove access, not bytes. Unsubstantiated until P06 replaces the path and P00-092/P00-094 resolve the existing exposure. |
| "Independent key transparency" / a "transparency log" or "verifiable by third parties" claim about the key | P02-053 approved **option A** (owner, 2026-11-16): this app keeps a client-checkpoint tamper-evident history only; the operator-controlled append-only tables are not an independent witness, and no third party can diff two views of them (ADR 0075). Witnesses would be P11-004 work. Two properties of the lint are deliberate: the negation must sit in the **same sentence**, so "...history only. Operator tables are not independent transparency." trips on its first sentence and is fixed by writing the disclaimer as one sentence, and a compound sentence that negates an unrelated clause self-exempts -- the same accepted trade as the media forward-secrecy rule. |

## 6. Existing repository wording that must change

Recorded here so P09-022 has a concrete target rather than a general instruction:

1. **`README.md`, notification feature bullet** — currently states *"E2EE messages still show their text on Android"* and describes local decryption as the E2EE behaviour. Under ADR 0080 this is **legacy-only**. It must be scoped explicitly, or it becomes a claim about the new suite that the new suite deliberately does not satisfy. **Corrected under P09-022 (2026-11-09).**
2. **The same bullet** asserts *"Plaintext never reaches the server, is never written back to the database and is never logged."* The first two are design properties; **"never logged"** is an evidence-gated claim (P09-015…P09-017, P09-043) and may not be stated as established before that review is performed. **Corrected under P09-022:** the first two are retained as design properties and the log claim is replaced with an explicit "not reviewed yet".
3. **Store listings and onboarding**, when written, inherit this policy by P09-028 and may not exceed §3.
4. **Account-deletion UI and `deleteAccount` KDoc** — asserted that photos, voice notes, and stickers are "permanently deleted". INC-002 falsified this: `delete_account` removes catalog rows, which orphans the physical files. **Corrected under P09-079** (2026-11-09); the strings now disclose that uploaded files may remain in server storage. ADR 0036's "Full compliance … and Storage objects" premise carries a correction notice. Do not restore the stronger wording until P06 lands and the owner validates it under P09-047.

## 6a. Mandatory assurance disclosure (P00-018, decided 2026-11-08)

The owner selected "no independent security review planned". This is a legitimate choice, but it changes what must be **said**, not only what must not be said.

Wherever the product describes its security — README security section, store listing, onboarding, and the security screen — it must state plainly that **the implementation has not been independently audited**. Burying this only in a policy page does not satisfy the requirement, because the E2EE claim and its assurance limit are material to the same decision.

Suggested wording, which may be translated but not weakened:

> MetoChat's encryption has not been independently audited. It is tested manually by the project owner against a documented scope. Do not rely on it for situations where a design flaw could put you at risk.

What this decision does **not** change:
- the evidence gates in §3 still apply in full;
- an upstream library audit still does not cover this integration, its FFI boundary, its storage provider, or its backend policies;
- manual owner testing is still not an audit (ADR 0074);
- a future decision to commission a review requires a new task and does not retroactively validate earlier releases.

## 6b. Enforcement (P09-080, added 2026-11-09)

This policy was previously advisory: P09-022 and P09-079 corrected specific wording by hand, and
nothing prevented it from drifting back. `tools/verify-product-claims.py` now checks it:

The first form checks all `strings.xml` locales plus the README; the second prints the rule table; the third
runs the tool's own unit tests. The block has **no comments on purpose** — interactive zsh treats a pasted `#`
as an argument, not a comment (see AUDIT-080).

```bash
python3 tools/verify-product-claims.py
python3 tools/verify-product-claims.py --list-rules
python3 -m unittest discover -s tools -p 'test_*.py'
```

Coverage: 15 rules across the §5 families, over every `strings.xml` locale (including `values-tr`)
plus `README.md`. It also **requires** the §6a not-audited disclosure in the README
`## Security status` section — a positive "independently audited" claim does not satisfy it.

Three behaviours are deliberate, each regression-tested:

- **XML comments are not claims.** The P09-079 guard-rail comment in the profile strings literally
  contains *"permanently deleted"*. Only element text is scanned, so the comment that exists to
  prevent the violation is not reported as one.
- **Mandated negations are not violations.** "has **not** been independently audited" and "does
  **not** erase uploaded files" are required disclosures. English negation is checked before the
  phrase; Turkish copular negation follows it ("kuantum güvenli **değildir**"), and morphological
  negation is a distinct word ("denetlenmemiştir"). Both directions were found by probe.
- **Account deletion is not file erasure.** Deleting the account row really is permanent, so
  "permanently delete your account" passes; the file-erasure rules require a file noun in the same
  sentence. INC-002 falsified the *file* claim, not the account one.

**Limits, stated plainly.** This matches known phrasings in English and Turkish. A paraphrased or
new-language overclaim will pass. A green run means *no known prohibited phrasing was found* — never
*the claims are accurate*. Human review under P09-047 and the M09 gate (P09-076) is still required,
and §3's evidence gates are untouched. No CI job and no build dependency were added.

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

## 7. Change control

- A new claim requires a new row with an evidence gate; it may not be added by editing marketing copy alone.
- Weakening a shipped behaviour that a published claim depends on requires updating the claim **before or with** the change, not after.
- P09-077 maintains the mapping from each published claim to its recorded evidence identifier.
- This policy approves wording rules. It validates nothing, deploys nothing, and checks no owner task.
