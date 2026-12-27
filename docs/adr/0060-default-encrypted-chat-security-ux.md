# ADR 0060: Default encrypted chat with optional identity comparison

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


- **Status:** Accepted for chat UX; local build and device validation pending
- **Date:** 2026-11-05
- **Scope:** Chat presentation and optional direct-chat safety-number comparison. Supersedes the
  header/composer/first-contact dialog presentation in ADR 0048 §2.2, not its encryption policy.

## Context

The direct-chat first key is pinned from the account directory (TOFU), and the first encrypted
message can be sent without a QR scan. The prior header nevertheless displayed *Unverified* and
repeated an optional *Compare codes* action above the composer. The security dialog showed the
same safety number it asked the user to type: copying this device's own number into that field
could set a local `Trusted` record without ever contacting the peer. These controls made an
already encrypted chat look broken and conflated encryption with independent identity checking.

An identical number on two screens does not synchronise their separate local trust records.
Neither a local `Trusted` record nor a matching pair of keys proves a person's real-world
identity. A malicious directory could substitute the *first* key before the pin exists; a later
comparison cannot undo ciphertext already sent to that substituted key (ADR 0048 §2.2).

## Decision

1. **Everyday chat:** A designated E2EE conversation displays the same quiet lock and encrypted
   label whether the local trust record is `Unknown` or `Trusted`. Neither an *Unverified* header
   label nor a comparison prompt appears above the composer. The Security menu remains available.
   The badge is about encryption, not a claim that the peer's identity was verified. Never label
   legacy plaintext chats or groups without an encrypted epoch as E2EE.
2. **Optional Security details:** Show the current complete safety number and its QR code, explain
   TOFU and the optional independently trusted comparison. The normal first-contact screen has no
   field in which to re-enter its own number. Scanning the peer's screen still compares the full
   number. A separate *I compared with them* action records the user's explicit **local
   attestation**, not cryptographic proof that they used an independent channel. The domain checks
   the peer account, displayed number, saved pin, rejection state and pending key change before
   and after persisting this assertion. It cannot clear a rejection or accept a changed key.
   Comparing or scanning is never required to send with a healthy first pinned key.
3. **Exceptions remain visible and fail closed:** Missing first-key preparation reports a
   retryable condition, not a request to scan a QR code; it does not send or schedule a hidden
   later send. A changed key, reported mismatch or conflicting peer account displays a warning.
   Changes retain the old pin and need the other person's full number or QR via the separate
   changed-key dialog. A reported mismatch also stays blocked until the peer's complete number
   matches; only these exceptional flows expose an entry field. An unsuitable key never triggers
   plaintext fallback. Candidate races, rejection persistence, decryption failures and media
   preflight retain the guards in ADR 0048 and ADR 0059.
4. **Scope boundary:** No cross-device verification sync, server `verified` flag, key transparency,
   new trust-service protocol or Supabase migration. The UX follows the principle of automatic
   encryption with optional identity comparison; it does not claim another product's security
   protocol or conceal the first-contact TOFU risk in Security details.

## Verification and release limits

- Common tests must cover the normal/exceptional presentation states, local manual attestation
  against stale/rejected/changed/account-conflicting keys, an unverified first encrypted send,
  scanner and full-number mismatch handling, and refusal of stale changed-key candidates.
- Manually check small layouts and screen-reader descriptions; compare the complete number on two
  Android/iOS installations, with different local verification histories. Normal chat should
  look the same on both, without a QR prerequisite. Test a reinstall/changed key, explicit
  mismatch, missing first key, offline return and an undecryptable message on actual devices.
- The existing unresolved designation-persistence and multi-device limits in ADR 0048/0059 are
  separate release risks. Do not claim unconditional E2EE across restarts or identity proof on
  the strength of this UX change. Static checks do not establish device behavior or security
  sign-off; run the local JVM and platform suites on equipped machines before release.
