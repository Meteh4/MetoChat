# ADR 0061 — MLS state loss, safe replacement and offline rejoin

- **Status:** Proposed. The first product path is in source; offline rejoin and device acceptance are open.
- **Date:** 2026-11-05
- **Scope:** Live MLS membership after an installation loses its local state; **not** old-message history (ADR 0059).
- **Later deployment note (read-only, 2026-11-05):** The `20270115`–`20270117`
  migration versions are now recorded on the linked development project and the activation
  function is present. References below to "source-only" or "not installed" describe the
  earlier snapshot when this ADR was drafted; neither the later records nor isolated SQL tests
  establish device-level acceptance. No migration or database change is authorized here. The
  proposed execution gates are in [the MLS device-independence plan](../../MLS_DEVICE_INDEPENDENCE_PLAN.md).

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
device must native-join and persist the Welcome before it ACKs. With the later source-only
`20270117120000` migration, the author must durably merge and ACK its own Commit and **all new
Welcome targets must ACK**; an ACKed target can then finish activation without the author
reopening. Unchanged retained members catch up on the signed ordered feed and ACK later; they
cannot send until their native tree agrees with the live roster. The user may also retain the
old session rather than revoke it; an old live signer then remains an MLS member until the user
explicitly ends that exact session. After activation, the live roster and native state must
agree for **both** directions of encrypted send. No peer is asked to scan a code or be online
at the same time, but an installation with no old MLS keys **still needs at least one retained
signer to run its foreground reconciler at some later time**. Until then the chat can remain
unavailable. This is a deliberate availability limit, not an MLS protocol requirement.

An isolated PostgreSQL fixture loads the real exact-session revoke RPC and tests direct and
group stale-roster denial, one-session revocation without affecting another live session,
Welcome visibility before recipient ACK, activation refusal while the ACK is missing, and
post-activation two-way SQL ciphertext routing. Its base64 payloads are **not MLS cryptographic
wires** and cannot prove native join, key persistence, peer delivery or decryption. UI/Kotlin
builds and actual signed devices are unverified.

## Do not remove the changed-membership ACK gate by itself

Before the source-only `20270115120000_mls_late_epoch_delivery.sql` migration, the successor
Welcome inbox required the pending predecessor and the Commit inbox excluded activated epochs.
The new migration retains per-installation routing after activation for a still-authorized,
signed-in retained Commit recipient. It also exposes the original targeted Welcome after
same-membership rotations only while the exact target signer remains in the current roster;
a later membership change, device revocation or exit fails closed. The ordered feed still
supplies Commit wires, never Welcome plaintext. The foreground closed-chat worker now stops
at the **exact** native Commit cursor and can ACK earlier Commits while replaying toward a later
hint, without treating a later application message or a different same-order ID as proof.
Isolated SQL tests pass; these Kotlin regressions and native/device behavior have not run here.

The follow-up source-only `20270116120000_mls_offline_rotation_activation.sql` allows an
**exact unchanged-roster, unchanged-revision, no-Welcome** self-update to activate after the
author's exact server Commit receipt. The honest client issues that receipt only after native
persistence; SQL alone cannot attest it. The gate retains the complete exact recipient rows and
live-roster check; no missing device or Welcome can be silently dropped. An offline recipient's
ACK remains null until it verifies the signed Commit in delivery order and persists its native
cursor. Two successive rotations and a recipient still waiting for its *initial* Welcome are
covered by isolated direct/group SQL tests. Native `accept_initial` now permits an exact
stored Welcome ACK retry after same-roster signed rotations only when the verified current
ledger/tree/roster still matches; a substituted Welcome or changed membership fails closed.
An OpenMLS/SQLCipher late-join/replay/decrypt/ACK-retry Rust regression was written but **not
run** here. This is not native or device acceptance. The existing Kotlin
rotation sender already attempts activation after its own authenticated native replay/ACK; it
does not require recipients to be online at the same time.

The strict `20270116` self-update exception alone does **not** authorize changed membership.
The follow-up **source-only** `20270117120000_mls_membership_liveness.sql` extends liveness to
an exact, complete changed-roster Commit only after the author's native-success-first server
Commit ACK and **every** new installation's targeted native-success-first Welcome ACK. The
activated original Commit remains in the signed, ordered feed and the still-joined device's
pending inbox even when another retained device is offline; no missing ACK is fabricated. For
a member removal with no targets, only the author's own ACK is required; for a multi-target
addition, **all** targeted Welcomes still gate activation. A joined target with its own exact
ACK may finish the transition if the author has already ACKed and gone offline. Its native
receipt is not cleared until activation confirms; an older build's already-cleared receipt is
recovered from an owner/session/device-bound, ACKed-target metadata inbox. The client fetches
the exact full Welcome, verifies its own persisted MLS group in native SQLCipher and re-ACKs
before trying to activate. A lost activation response retries the identical ID, including
after same-roster rotations, never an invented native group. When the author comes back after
a target activated and another member advanced the epoch, the author's exact native-merged,
ACKed, server-confirmed outbox is marked activated **before** consuming the newer ordered
Commit; otherwise that still-open outbox would block native catch-up. A later server roster
alone never authorizes the marker or a message send. SQL receipts cannot prove this native
validation; Kotlin tests were written but not compiled/run. Isolated PGlite direct,
three-member removal and multi-target group tests pass with synthetic wires; no device decrypt
or live PostgreSQL concurrency was tested. The migration is **not installed on linked dev**.

A wiped device still cannot rejoin by self-update or by account authentication alone. Someone
with the **current** native signer must publish its device-change Commit at least once (not
necessarily while the new device is online). No claim is made that this solves independent
no-signer rejoin, gaps caused by being removed and re-added, or historical message recovery.
A received/queued wire is never an ACK of a signed transition; keep exact Welcome/Commit
routing, expiration/retention policy, conflict rejection and native crash/replay gates before
shipping this relaxed activation to real devices.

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
