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

`core:network` has DTOs and RPC transport for these rows. `core:data` has fail-closed initial
creation and receipt coordinators behind a **currently unimplemented** native store port;
none is wired into the shipping composer. The Rust code under `tools/openmls-feasibility/` is an
isolated experiment. Do not feed Welcome bytes to Room's plaintext JSON outbox.

The isolated PGlite SQL tests (no live database or PostgreSQL concurrency verification) are:

```bash
npm test --prefix tools/group-e2ee-tests
```

The `mls-initial-welcomes.test.mjs` suite checks multiple installations, cross-conversation and
unbound KeyPackage rejection, exact retry, target permissions, inbox pagination, stale roster,
revocation and **non-activation**. It uses placeholder ciphertext, not cryptographically valid
OpenMLS messages. A separate native test must authenticate the actual MLS wire before any ack.
