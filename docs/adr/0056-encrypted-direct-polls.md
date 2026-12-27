# ADR 0056: Encrypted polls in direct conversations

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


## Status

Proposed. The migration and clients must be deployed together and verified on two devices before release.
This supersedes ADR 0048's plaintext-only poll restriction for direct conversations.

## Decision

A poll question, options and choice mode travel inside the same authenticated encrypted message
as any other E2EE content. Its option identifiers are scoped to that poll. The server does not get
question or option text. Each participant writes one encrypted ballot per poll; it replaces their
previous ballot, with an encrypted empty ballot representing withdrawal. A ballot is bound inside
its ciphertext to the conversation, poll message and voter. Ballots are padded to a fixed plaintext length so ciphertext length does not expose the number of
selected options or distinguish a withdrawal. The receiver checks the author's pinned
identity key as well as all three bindings and derives counts locally. A malformed ballot, missing
peer key or failed fetch makes results unavailable rather than reporting a fabricated zero count.
Only direct conversations use this scheme; group encryption requires a separate group-key design.

The database stores ciphertext and routing metadata: poll message ID, voter account, update time,
nonce and sender key fingerprint. It therefore knows that a participant voted and when, but not
which options they chose. There is no anonymous voting guarantee. As with the existing message
protocol, a malicious server can withhold or roll back valid data; this is not a transparency log.
The last accepted database write wins when two installations of the same account vote concurrently.
Offline or unauthenticatable results are marked unavailable and voting is disabled until refreshed.

Read/write RPCs check conversation membership and a live encrypted direct-chat poll; the ballot
store has no direct client grants. Deleting a poll for everyone purges its ballots. A broadcast
signals changes without including ballot content. Message ciphertext remains in the local database;
opened poll content and derived results are kept in memory, never persisted in plaintext.

## Compatibility and rollout

Older clients can open the sealed poll content but cannot interpret encrypted ballots and may show
incorrect counts or fail to vote. Both participants need a compatible app version. Deploy the
migration before releasing the clients; without it encrypted sends fail rather than falling back
to plaintext. Validate sender and recipient, both platforms, vote changes and withdrawals,
offline/reconnect, tampering, deletion, key changes and old-version behavior before release.
