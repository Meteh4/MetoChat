# MLS pre-release transport — not activated

These migrations are **not deployed to the linked Supabase project**. They are not a messaging
security approval, a release switch, or a replacement for `verify_before_send`. Do not apply
or enable them in production until native Android, iOS and Desktop implementations, a complete
membership-Commit protocol, encrypted media, authenticated per-device identity, and full
end-to-end tests exist. In particular, a database cannot prove an opaque MLS Welcome is valid.

- `20261202120000_mls_device_key_packages.sql`: current GoTrue installation directory, Ed25519
  key registration and single-use KeyPackage publication/claim. An unregistered or new session
  blocks bootstrap rather than disappearing from the roster.
- `20261203120000_mls_application_transport.sql`: disabled-by-default MLS session state, an
  isolated opaque application-message relay and legacy downgrade guards. The app has a guarded
  route, but it is unavailable without a native session provider.
- `20261204120000_mls_initial_welcomes.sql`: conversation-, bootstrap- and sender-device-bound
  claims (exact lost-response retries return the same KeyPackage), a single immutable ciphertext
  Welcome addressed to **every other enrolled installation**, a
  per-installation keyset-paginated offline inbox, exact sender confirmation and a routing receipt.
  A receipt alone does not attest a successful native join and does not enable messaging. A later
  membership change requires ordered MLS Commits, not a second initial Welcome.
- `20261205120000_mls_pending_legacy_guards.sql`: immutable MLS-from-creation marker, new
  direct/group creation RPCs without plaintext group names or legacy member-added messages,
  and legacy message/media/title/URL-unfurl guards **from creation onward** (including while a
  Welcome is pending). A former legacy conversation cannot be relabelled MLS-only. A group must
  use a future native-encrypted title path. A session cannot be inserted without a matching
  initial Welcome or advanced beyond epoch 1 before an ordered Commit transport exists. These
  are server-side *downgrade checks*, not a proof of MLS validity or readiness to activate.
- `20261206120000_mls_client_routing_requirement.sql`: participant-scoped, fail-closed client
  routing for MLS-only conversations, including the interval before the first Welcome.
- `20261207120000_mls_initial_activation.sql`: only the enrolled original sender can activate
  the exact epoch-1 group after **every** target installation has acknowledged its Welcome and
  the participant and device snapshot still matches. A server receipt is not native MLS proof;
  a native group must first be re-opened with independently authenticated device pins.
- `20261208120000_mls_forward_inbox.sql`: ordered application-message cursor and join boundary;
  a new device cannot read earlier opaque wire rows. This is separate from UI timeline paging.
- `20261209120000_mls_only_new_conversations.sql`: revoke authenticated access to legacy
  plaintext-capable direct/group creation and old group title/photo/membership RPCs. These
  permissions must not be deployed alone as a purported working E2EE release. The protected
  creation RPCs remain available but cannot encrypt a group title or run without a native store.
- `20261210120000_mls_notifications_and_reads.sql`: MLS read/clear cursors in committed delivery
  order, an account badge that includes unread MLS wires, and an identifier-only `mls_message`
  push event. The Edge Function rechecks current membership, join/read/clear order, mute and
  preference switches before sending an intentionally generic alert. The old plaintext group
  invitation trigger is suppressed for MLS-from-birth/protected groups. Android recognizes the
  MLS protocol marker and omits legacy inline reply and unauthenticated mark-read actions;
  iOS receives the generic APNs alert. This does **not** make the opaque server wire decryptable or prove APNs
  device delivery. MLS read receipts in the current chat UI still need native-tested treatment.
- `20261211120000_mls_key_package_availability.sql`: an authenticated installation can count
  its unclaimed, unexpired KeyPackages and confirm the exact public ref/wire/expiry after a lost
  publish response, even if one was subsequently claimed. No other installation can inspect
  or confirm its inventory; the server's answer is not independent identity proof.

`core:network` has RPC transport for these rows and MLS-from-birth conversation creation.
`core:data` reserves each public bootstrap retry ID in the owner-bound Room metadata table
**before** the first KeyPackage claim; ratchets, trust pins, encrypted drafts and Welcome bytes
must instead live in ONE OS-protected native session store. The used direct-chat repository now
calls only the MLS-from-birth provisioner. If that native store has not enrolled this owner and
installation, it refuses creation **before** calling any RPC. A conditional foreground/reconnect
loop joins and ACKs recipient Welcomes and retries durable sender activation when a native store
is installed. MLS text send, including replay of a previously committed wire, requires an
independent native `isVerifiedForSend` check while the verify-before-send policy remains in force.
The group repository refuses a new group with a plaintext title instead of silently dropping
its name or using a legacy RPC; old group mutation and unencrypted group-photo upload are also
blocked before sending content. This is **not a usable first-public-release group experience**.

No Android/iOS/Desktop native provider is registered. `core/mls-native` now has a SQLCipher-only
signer/KeyPackage store, epoch-1 group/Welcome and application send/receive/history/draft code,
plus bounded v1 enrollment and v2 session C ABIs. `NativeMlsSessionAdapter` maps these to the
KMP session contract, but has no platform bridge implementation or DI registration. Native Rust
and KMP tests were written but could not be compiled/run here. There is still no app-connected
session provider, platform host binding, independent identity verification, OS vault binding or
membership Commit transport;
`tools/openmls-feasibility/` remains an isolated plaintext-capable experiment.
These coordinated code paths have not been compiled or device-tested. Sign-out/account-switch cleanup keeps the local owner
unpublished when database or file wiping fails. Do not feed Welcome bytes or MLS drafts to
Room's plaintext JSON outbox or store.

The isolated PGlite SQL tests (no live database or PostgreSQL concurrency verification) are:

```bash
npm test --prefix tools/group-e2ee-tests
```

The `mls-initial-welcomes.test.mjs` suite checks multiple installations, cross-conversation and
unbound KeyPackage rejection, exact retry, target permissions, inbox pagination, stale roster,
revocation and **non-activation before the cutover RPC**. `mls-initial-activation.test.mjs` checks
all-device receipts, account/session permissions, directory changes, idempotent activation,
application-wire acceptance after cutover and plaintext refusal. `mls-only-conversation-creation.test.mjs` checks new direct/group
creation, immutable birth mode, plaintext rejection before a Welcome and refusal to convert a
legacy chat and authenticated clients' loss of legacy creation/group-management EXECUTE
privileges. These use placeholder ciphertext, not cryptographically valid OpenMLS messages.
The older application-transport-only suite loads migrations only through 20261203 and tests its
isolated transport rules; it does **not** represent authorization to enable a complete MLS group.
`mls-notifications-and-reads.test.mjs` covers the exact SQL event, active/legacy read cursors,
post-join and clear boundaries, badge counts, and revoked-session failures with opaque fixture
wires. The Edge Function's pure recipient/payload tests run via
`deno test supabase/functions/send-push/mls_test.ts`. They do not call real FCM/APNs.
A separate native test must authenticate the actual MLS wire before any ack. KMP coordinator and
repository tests have been added but could not be compiled in this sandbox (no JDK/Gradle).

Still missing before release: independently authenticated device pins, a complete production
SQLCipher/OpenMLS **group/session** store with resolved lockfile and Android/iOS/Desktop bridges,
ordered authenticated membership Commits, encrypted attachments and group-title metadata,
durable offline native outbox for unsent user drafts, and real device and PostgreSQL concurrency
tests. The old RPC
*definitions* remain for historical compatibility, but `20261209120000` removes their client
EXECUTE privileges **only if applied**. This is not a working universal E2EE cutover: a
missing native provider refuses new chats; a group cannot yet be created with a name. The
`verify_before_send` policy remains in place. Do not deploy these migrations to the linked
project as a substitute for working native send/receive on every target.
