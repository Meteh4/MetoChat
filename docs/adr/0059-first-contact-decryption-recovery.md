# ADR 0059: Recovering an unopened first-contact ciphertext

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


- **Status:** Accepted for the client-side recovery path; device validation pending
- **Date:** 2026-11-05
- **Scope:** Direct-chat opening and local preview refresh; does not replace ADR 0048 or ADR 0052

## Context

A newly received direct-message ciphertext can arrive before this installation has loaded its
identity, pinned the sender's first device key, or stored the conversation's participant row.
The opener correctly leaves it sealed. It used to retry only when a message/reaction/read-cursor
emitted a new timeline; a peer row arriving while `peerLastReadAt` remained null was not a
trigger. A subsequent QR action could coincidentally cause a refresh, giving the misleading
impression that scanning the peer's code was needed to open the first message.

These races are **possible explanations**, not a diagnosis of any particular installation.
A ciphertext encrypted to another installation's public key, a lost private key, a changed
sender key, and malformed ciphertext are different conditions. Repeating a lookup cannot
repair the first two or recover lost history.

## Decision

- Keep ciphertext sealed on every failed check. Prepare the local identity before opening
  previews or reading a pinned peer key. Observe local peer-pin/identity readiness and the
  locally resolved conversation peer, not only the read cursor. Reopen an unchanged ciphertext
  when this state becomes ready, including the chat-list and single-chat previews. Only
  successfully authenticated plaintext is retained in the in-memory opening cache.
- For a **visible, online chat with unavailable participant/key state only**, attempt three
  additional opening passes after 1, 2, and 4 seconds. Stop on success, when hidden, or when
  offline; a later foreground/reconnection may start a fresh bounded series. Throttle
  incoming first-pin directory lookups to at most one per conversation per two seconds, so
  many sealed rows do not fan out into many remote requests. Sending is not throttled by this
  incoming-read policy.
- Report one aggregate, actionable reason per chat, with a later more serious reason allowed
  to replace a transient one: key/participant unavailable, sender/role mismatch, or ciphertext
  that this device cannot decrypt. Failure text states possibilities rather than attributing
  damaged data to a particular device without evidence. A safety-number comparison does not
  restore a missing private key.
- First-contact TOFU stays encrypted and unverified until optional independent safety-number
  comparison; it does not require a QR scan. Explicit rejection, pending key change, conflicting
  participant/account, and malformed first keys (including Base64-decodable non-curve points)
  cannot be adopted by automatic retry. An invalid pending curve point cannot replace a pin even
  after a comparison; valid changed keys still need independent confirmation. No plaintext fallback.
  Rejecting a safety number invalidates previously opened in-memory chat results. Opened
  timelines are also scoped to the local identity, saved peer pin, resolved participants and
  trust state; previews check the local identity before reusing plaintext. The chat's safety
  number and encryption badge observe local pin/identity readiness as well. On a live opening
  pass, cached content
  cannot bypass a newly observed pin or identity change. A warm chat snapshot can still show
  content that was opened under the previous accepted key until the live pass completes;
  explicit rejection in the chat evicts that snapshot immediately. Never treat the warm
  snapshot as proof that a changed key is trusted.

## Consequences and limits

This is a local refresh/diagnostic fix, **not** per-device ciphertext fan-out. The current
account directory selects one latest published device key. An independently keyed second
installation may still be unable to read a message addressed to the first. A QR for comparing
**another person's** safety number differs from the QR that explicitly links **one's own**
installation by transferring the account key (ADR 0052). Neither QR can re-create a lost
private key or automatically decrypt already inaccessible history.

This change does not add key transparency, a ratchet, old-key archival, multi-device fan-out,
private-key recovery, or group-message recovery. Those need separate protocol decisions,
secure rollout, and real-device two-or-more-installation tests. The local unit tests cover
readiness emissions, retry cancellation, error mapping, and fail-closed trust behavior;
source/static checks alone do not establish on-device decryption or diagnose the reported case.
