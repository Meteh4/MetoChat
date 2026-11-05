# ADR 0061 — MLS state loss, safe replacement and offline rejoin

- **Status:** Proposed. The first product path is in source; offline rejoin and device acceptance are open.
- **Date:** 2026-11-05
- **Scope:** Live MLS membership after an installation loses its local state; **not** old-message history (ADR 0059).

## State loss is not authentication

An Apple/Supabase sign-in authenticates an account session, not a member of an existing MLS
signed tree. A fresh installation gets its own device ID, MLS signer and KeyPackages. It must
not clone the lost SQLCipher/OpenMLS vault, accept a server-supplied `roster` as a signed tree,
pretend that prior ciphertext is decryptable, or fall back to plaintext. A live GoTrue session
for the old device does not prove the old private keys still exist. The service must not infer
which old installation is lost from the platform, display name or stale `last_seen_at`.

## First safe path (source implementation, not a device acceptance claim)

When a loaded MLS chat is not encrypted on this installation, Chat offers a link to a
lost-installation mode of the signed-in Devices list. The user can inspect session creation
and activity and, **only if they recognize the exact erased/lost session**, confirm ending that
one session. A stale/loading/failed list cannot authorize the action; the final dialog checks
the chosen noncurrent session ID and sign-in time against the refreshed list. No chat navigation,
background sync or server query revokes it automatically; the
bulk sign-out action is absent in this mode. A present and still-joined member's foreground
`MlsDeviceAutoReconciler` can then detect the changed active directory, verify a KeyPackage,
stage an authenticated Commit, target a Welcome to the new device, and publish it. The new
device must native-join and persist the Welcome before it ACKs; every retained member must
process and ACK the signed Commit before activation. After activation, the live roster and
native state must agree for **both** directions of encrypted send. No peer is asked to scan a
code or be online at the same time, but this implementation still needs at least one retained
member to run its existing foreground reconciler at some later time. Until then the chat can
remain unavailable. This is a deliberate availability limit, not an MLS protocol requirement.

An isolated PostgreSQL fixture loads the real exact-session revoke RPC and tests direct and
group stale-roster denial, one-session revocation without affecting another live session,
Welcome visibility before recipient ACK, activation refusal while the ACK is missing, and
post-activation two-way SQL ciphertext routing. Its base64 payloads are **not MLS cryptographic
wires** and cannot prove native join, key persistence, peer delivery or decryption. UI/Kotlin
builds and actual signed devices are unverified.

## Do not remove the all-ACK gate by itself

`get_mls_epoch_welcome_inbox` selects a pending Welcome only while the conversation still
matches its `from_epoch` and `from_roster`. A server activation without the recipient's
native-persisted ACK can hide that Welcome from a later installation. Similarly, the
pending-Commit inbox excludes activated Commits; a member that has been offline through
successive epochs needs a tested, ordered replay path before it can safely send or reconcile.
Decouple liveness from ACKs only together with durable per-device Welcome/Commit delivery,
authenticated ordered replay across epochs, expiration/retention limits, resync-on-gap,
conflict rejection, and exhaustive client/SQL/native crash tests. A received/queued wire
is not an ACK of a signed, durable native transition.

## Future independent offline rejoin (not implemented)

RFC 9420's External Commit and RFC 9750's state-loss rejoin can remove the need to wait for a
retained member to come online, **provided** the new device gets an authenticated, current,
`external_pub`-bearing GroupInfo and an authorization policy trusted by every participant.
A login alone is not that policy. Design account-device authorization, signed GroupInfo
publication with epoch/fork checks and bounded freshness, native external-commit/resync for
the old leaf, KeyPackage/identity pinning and participant-scoped anti-rollback before making
such a route available. It must never let a compromised account silently replace another
member or roll back a group. Existing members can be offline only if ordered Commit replay
and eventual convergence are proven; a group fork or conflicting pending Commit fails closed.
This path cannot decrypt messages from before the new leaf joins. Old-message recovery needs
an independently encrypted, previously created archive and user-held/OS-synchronised secret
(ADR 0059); neither feature substitutes for the other.

**Acceptance for this staged work:** verify exact selection and confirmation on device, old
session denial, other sessions retained, valid native Welcome and signed Commit on both direct
and group, both directions of decrypt/send after activation, delayed/offline join and crash
replay, and no plaintext/legacy fallback. Offline independent rejoin and history restore have
separate acceptance gates. Never describe the first path as already satisfying them.
