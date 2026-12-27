# ADR 0057: Group end-to-end encryption rollout

> **Superseded — E2EE/MLS removed (ADR 0087, 2026-12-27).** End-to-end encryption is not in the app: messages are stored and synced as plaintext (local database v25; Supabase migration `20270119120000_plaintext_messaging.sql`). This ADR is retained as the historical record of the removed design; it no longer describes current behaviour.


## Status

Proposed; **not fully integrated, validated, or enabled**. The current group sender-key SQL and
client components alone do not provide all-group encryption. Do not display an encrypted-group indicator until the whole protocol
and acceptance tests have passed. [ADR 0058](0058-protocol-first-automatic-e2ee.md) sets the
pre-release product goal; it does not enable this scaffold or waive its security gates.

## Product decision

MetoChat is not publicly released: there are **no production legacy groups**. At first public
release, every group must encrypt all user-generated content from creation, just like direct chats.
There is no requirement to preserve or upgrade plaintext histories of pre-release test groups;
any disposal/reset of development data needs separate explicit authorization and is not happening
now. The existing plaintext-capable group paths are development scaffolding, **not** a launch mode.
An unavailable member key must stop sends, never fall back to plaintext. Old clients must be refused
by the server; no group can be created with a plaintext mode or bypass the encrypted-write guard.
This release goal supersedes this ADR's earlier plan to retain plaintext existing-group history.
The sender-key design below documents pre-release work; it may be replaced by the reviewed group
protocol chosen under ADR 0058 rather than completed unchanged. Its membership, sender-authentication
and fail-closed requirements remain acceptance criteria.

## Required design

Each group membership change advances a monotonically increasing epoch. Each sender creates a
fresh, cryptographically random sender key for every epoch and distributes it only to the current
members, using an authenticated pairwise envelope for each recipient, including the sender. The
envelope binds group, epoch, sender, recipient and recipient key fingerprint inside the ciphertext;
`GroupSenderKeyEnvelopeCodec` is only this building block, not the completed group protocol. The
caller must source keys from authenticated and pinned identities, validate membership, verify
sender keys, persist keys securely, and encrypt each message and attachment with a reviewed
construction. `groupKeyRecipients` checks completeness against a supplied snapshot and refuses
missing or unpinned keys; it cannot authenticate that snapshot by itself. The sender must refuse
to send if any required member key is missing or untrusted.

All group members know a sender key, so an AEAD tag under that key **cannot authenticate the
sender against other members**. Group message and ballot ciphertexts must also carry an independently
verified sender signature, bound to the group, epoch, sender, message identifier and ciphertext.
A message-only shared MAC must never be presented as sender authentication. The standalone
`GroupMessageCipher` combines authenticated encryption with the separate P-256 signing key in
`GroupMessageSignature`; the signature and ciphertext are bound to the group, epoch, sender and
client message ID. The key distribution envelope carries the signing public key alongside the
encryption key, bound to the sender's pinned identity, group and epoch. Only the self-addressed
envelope carries the signing private key, encrypted to the sender's account identity; this allows
linked devices with that shared identity to recover the sender's existing epoch key. Peer envelopes
must never contain it. The private/public signing pair is checked before it is accepted. These components are not
yet connected to message transport or secure key storage. Full integration and security review
are prerequisites, not implementation details.

Membership changes and message acceptance must be serialized on the server: after removal commits,
a message sealed against the preceding epoch must fail and be retried only after the sender has
obtained the new membership and rotated its key. This prevents accidental use of an old key under
normal server operation. A removed member retains any plaintext, attachments and old keys already
received, so past access cannot be revoked. A newly added member must not receive previous epochs'
keys automatically; any historical access policy requires an explicit separate design.

The currently deployed `group_sender_keys` scaffold publishes only public key material and does not
implement secret delivery, atomic membership rotation or message encryption. Do not enable it as
if it did. The proposed, not-yet-deployed `20261121120000_group_key_delivery` migration adds
ciphertext-only per-recipient deliveries, membership and device-key epoch bumps and atomic,
idempotent batch publication. It is not a complete group protocol: in particular message writes
must still enforce the current epoch and refuse plaintext. Its device-key trigger conservatively
rotates in ambiguous multi-identity cases and needs production load and concurrency testing.
Pre-release rollout and minimum-client enforcement must cover *every* group, not migrate production
legacy groups. Linked devices currently share an account identity as in ADR 0052; restores, key
changes, unknown/offline members,
concurrent publication by linked devices and recipient verification need explicit failure/recovery
flows. Sender keys live in the device-local key store beside the identity key, scoped to that
identity and bounded to the newest 16 epochs per sender; re-keying cannot grow the database without
limit, and an epoch this device never held is unreadable rather than guessed. A losing device must recover the winning self-envelope rather than replace its key.

The sender-key distributor that exists next to those primitives is deliberately strict. It builds a
fresh key only after a complete snapshot, refuses to publish if any member lacks a key, if a member
key no longer matches its locally accepted pin, or if the server names a different key for this
account. One envelope per member — the sender included — is sealed before anything is sent, and the
whole batch is published or nothing is; a rejected publish leaves no key behind, so no message can
be sealed against an epoch the server did not accept. Member keys are accepted on first use and a
change fails closed until a user confirms it; that detects substitution after first contact but
cannot protect the first contact itself. Linked devices of the same account open only the
account-addressed envelope, and a losing device adopts the winner's key instead of replacing it.
Reading a peer's sender key requires that peer's pin.

The server side of message acceptance is proposed in `20261122120000_group_message_acceptance`:
groups gain a server-controlled `group_e2ee_enabled` flag, a `BEFORE INSERT` guard refuses any
plaintext or unsigned row in an enabled group (so the direct-encryption RPC cannot be used to
bypass it either), and `send_group_encrypted_message` locks the conversation, compares the supplied
epoch with the current one, and requires the caller's complete delivery batch for exactly the
current membership. A stale epoch or a missing batch is refused before anything is stored. The flag
currently defaults to false for pre-release groups; that is a **development-only** transition
mechanism, not the production policy. Before release, group creation must be encrypted by default.
Any plaintext test groups may be discarded and re-created only with separate authorization; their
history need not be migrated. Database-level guards must refuse plaintext user content regardless
of the flag or RPC. Leaving it false permits plaintext in the current scaffold and therefore blocks
public release.

The client seam is `GroupMessageCipherSession`: sealing first publishes (or reuses) this device's
epoch key, then signs the group/epoch/sender/client/ciphertext/nonce context, and returns an explicit
refusal — never plaintext — when the epoch moved, a member key changed, this account left, or a
linked device's envelope did not open. Opening looks up the sender's pinned epoch key and verifies
the signature before AEAD decryption, so a member holding the shared sender key still cannot
impersonate another member.

The message repository now uses that session for a group the server reports as encrypted
(`get_group_e2ee_state`): a send is sealed for the current epoch with this device's own signing key,
retried with the sealed copy it already made, and refused visibly — never downgraded — when sealing
fails. Opening a row that carries an epoch and signature always goes through the group path, so a
direct-chat key can never open a group row and an unauthenticated group row is never shown. The seal
markers travel inside the stored `MessageContent`, so no Room column or database migration was
needed; an older row decodes with `null` markers and keeps the direct path.

An edit re-seals the row for the group's current epoch and signs it again
(`edit_group_encrypted_message`), so an edited group message stays as private as the message it
replaces; `message_details` now carries `signature` and `group_epoch`, without which a reaction, a
star or an edit would hand the device a row that no longer says it is a group ciphertext.

A forward into a group that seals its messages is re-sent from the device instead of being copied
by the server (`requiresSealedSend`), so a plaintext message forwarded into such a group cannot land
there in the clear.

The Groups tab opens each sealed newest message after reading the paged Room row: the stored row
stays ciphertext, while `SealedPreviewOpener` authenticates the signature and epoch key and fills
only the emitted in-memory preview (including messages sent by this account). Identity readiness
retries a cached row after sign-in. `get_my_group_conversations` and, after the group-search sealed
preview migration, `search_my_group_conversations` carry the ciphertext, nonce, sender key id,
client id, signature and epoch. A preview that cannot be opened — no key for that epoch, a
signature that does not verify, a row that predates the switch — shows the generic "encrypted
message" label instead, never the ciphertext. Search in such a group runs on the device
(`SearchMessagesUseCase.isLocalOnly`), because the encrypted columns the server sees cannot be
matched, and an in-app notification gets its text from the same opened preview, so the banner and
the row behind it agree.

A group poll is sealed like every other group message, and its ballot is sealed separately: the
voter's choice is encoded with the poll and voter inside the payload, padded to a fixed length so
the ciphertext does not say how many options were picked, then sealed and signed with the voter's
own epoch sender key (`set_encrypted_poll_ballot`). The server stores the opaque blob, the voter and
the epoch, and every member counts the ballots on the device (`tallyEncryptedPoll`) after checking
each signature against the voter's pinned key and the poll id inside the payload. A ballot from a
member who is no longer in the group is not counted, and when the member list or the ballots cannot
be read the poll says votes are unavailable rather than showing a false zero.

Required release state (not currently achieved): every group is encrypted, so a client that cannot
seal a group message fails visibly and must be updated. A membership event stays exempt from the
guard — the server already owns the member list, and sealing it would need a key from the member who
was just removed. This server-authored membership metadata must not be described as private content.

In today's development implementation, a plaintext test row predating an enabled-group switch stays
readable, but editing it is refused rather than writing new text in the clear. This is not a
requirement to carry plaintext group history into the public release: dispose of such test data only
after separate approval, then verify none remains.

Media in a group takes the same path as a direct sealed chat: the file is uploaded as ciphertext
and the key that opens it travels inside the sealed content, so a caption is never private while the
photo beside it is readable by the server.

What is still missing before any group may be called encrypted: the repository-level group send and
the ballot path have no automated Kotlin test (the signing and tally rules are covered by the
Postgres acceptance tests and the ballot codec tests), and none of it has run against the real
crypto providers on an Android, iOS or desktop device. The switch itself is
`set_group_e2ee_enabled(group, enabled)` — callable only by the service role, so an app cannot opt a
group in; it returns the previous value and rotates the key epoch only when the value actually
changes, and it is deliberately not run by the migration, because enabling a group refuses plaintext
from every client that has not updated yet. None of this has run against the real
Supabase project or the Android/iOS/Desktop crypto providers.

Text, replies, edits, locations, stickers, attachments, previews, local search, rich notifications,
forwards, deletions and polls are sealed through the same session; each one that could not be sealed
is refused visibly instead of being written in the clear. File bytes and file keys are protected
before upload, as in a direct chat. Group polls count independently authenticated encrypted ballots
on the device. Any content type added later must take this path before it ships: no UI may claim that
an entire group is encrypted while one content type still uses the plaintext API.

## Security boundaries and verification

The service still sees membership, routing and timing. A malicious server can withhold or replay
messages, deliveries or membership state and can equivocate about membership without a transparency
mechanism; epoch checks alone cannot prevent this. As with ADR 0048, do not claim Signal/WhatsApp
protocol equivalence, forward secrecy or post-compromise recovery without independently reviewed
protocols that actually provide them.

Before rollout, run cross-platform tests for concurrent sends and removals, adds, offline/reconnect,
missing and changed member keys, malicious/replayed/rebound deliveries, direct and group poll
regressions, files, deletion, account switching, linked devices and old-client downgrade attempts.
Test migrations and RLS on an isolated project, then perform two-or-more-device end-to-end tests and
obtain security review. A database schema parse is not a substitute for these checks.
