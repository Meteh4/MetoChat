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
  isolated opaque application-message relay and legacy downgrade guards. No app calls this as a
  working send path.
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

`core:network` has RPC transport for these rows and MLS-from-birth conversation creation.
`core:data` reserves each public bootstrap retry ID in the owner-bound Room metadata table
**before** the first KeyPackage claim; ratchets, trust pins and Welcome bytes must instead live
in a separate OS-protected native store. The fail-closed creation and receipt coordinators still
  have a **currently unimplemented** native store port and are not wired into the shipping composer.
Sign-out/account-switch cleanup now keeps the local owner unpublished when database or file
wiping fails. The Rust code under `tools/openmls-feasibility/` is an isolated experiment. Do not
feed Welcome bytes to Room's plaintext JSON outbox.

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
legacy chat. These use placeholder ciphertext, not cryptographically valid OpenMLS messages.
The older application-transport-only suite loads migrations only through 20261203 and tests its
isolated transport rules; it does **not** represent authorization to enable a complete MLS group.
A separate native test must authenticate the actual MLS wire before any ack.

Still missing before release: independently authenticated device pins, native owner-bound encrypted
storage and platform bridges, ordered authenticated membership Commits, MLS application
composer/receiver integration, encrypted attachments and group-title metadata, and real device
and PostgreSQL concurrency tests. **The old creation/send RPCs still exist and can create legacy
chats:** the MLS-only RPCs do not make the shipping app universally E2EE. A universal plaintext
rejection/cutover is required before the first public release, but must not be deployed as a
substitute for a working native send/receive path. The existing `verify_before_send` gate remains.
