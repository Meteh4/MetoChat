# ADR 0087: End-to-end encryption removed — plaintext messaging

- **Status:** Accepted (owner decision, 2026-12-27). E2EE is **not** in the app and is not
  scheduled: the owner directed that end-to-end encryption will not be part of the product
  for now. Reintroducing it requires a new ADR and a new evidence gate, not an edit of an
  older one.
- **Date:** 2026-12-27
- **Supersedes:** The encryption design in ADR 0048, ADR 0050, ADR 0051, ADR 0052,
  ADR 0054, ADR 0056, ADR 0057, ADR 0059, ADR 0060, ADR 0064, ADR 0065, ADR 0066,
  ADR 0067, ADR 0068, ADR 0075, ADR 0076, ADR 0077, ADR 0078, ADR 0079, ADR 0082,
  ADR 0083, ADR 0084, ADR 0085 and ADR 0086 in full; the encryption/MLS parts of
  ADR 0005, ADR 0036, ADR 0038, ADR 0046, ADR 0049, ADR 0055, ADR 0070, ADR 0074,
  ADR 0080 and ADR 0081. Their non-encryption decisions stand where those ADRs make any.
- **Implemented by:** Supabase migration `20270119120000_plaintext_messaging.sql`
  (server) and local Room database v24 → v25 (`MIGRATION_24_25` in
  `core/database/.../MetoDatabaseMigrations.kt`). Both shipped with the plaintext
  switch; this ADR records the decision and aligns the living documentation with it.

## Decision

MetoChat does **not** provide end-to-end encryption. Concretely:

- Message content (text, poll questions/options, locations, link previews, reply
  references), attachment files and sticker media are **stored on the server as the
  client sent them** and synced to the recipient's devices. The server (and anyone with
  database or Storage access) can read them. TLS protects the transport; it does not
  protect content from the server.
- The local Room database holds the same content in plaintext on each device. There is
  no device identity key, no vault, no sealed drafts/outbox, and no MLS state.
- Push previews follow the user's "show message text" switch: when it is on, the
  server builds the preview from the stored message and sends it through FCM/APNs
  (and the device may enrich an Android notification from its local cache); when it is
  off, notifications carry the kind of message only.
- No documentation, store copy, UI string or release note may claim end-to-end
  encryption, zero-knowledge storage, or that only the devices in a conversation can
  read messages. The binding register is `docs/security/product-claims-policy.md`.

## Why

The E2EE/MLS programme (ADR 0048's legacy X25519/AES-GCM suite, then ADR 0064's
OpenMLS selection) was never completed: no milestone gate passed, no library was
integrated into the shipped client, and the server surface built for it was removed by
the plaintext migration instead of being kept as a half-true claim. The owner chose to
ship a working plaintext messenger whose documentation says exactly that, over a
messenger whose documentation claims encryption the code does not provide. This ADR
makes that choice explicit so the documentation alignment that follows it has one
decision to point at.

## Consequences

- **Trust boundary:** Supabase is no longer a blind relay; it is a trusted content
  store. `docs/security/supabase-trust-boundary-matrix.md` and
  `docs/security/product-claims-policy.md` §4 describe the current boundary; their
  pre-2027-01-19 target-design tables are historical.
- **Metadata is unchanged, content is added:** the service already saw accounts,
  social graph, conversation membership, timing, sizes and attachment existence; it
  now also sees message and media content itself.
- **Deletion wording:** "deleted for everyone" still removes the server row content
  and queues the attachments for deletion, but it never meant — and must not imply —
  that recipient devices, exports or screenshots stop holding copies.
- **Storage incidents:** INC-001 happened because E2EE media never registered
  attachment rows; the attachment registry (`2027011812xx` migrations, ADR 0070) is
  the plaintext-era fix for that mechanism. INC-002 (catalog-row deletion without
  physical erasure) is a Storage-lifecycle property, not an encryption one, and its
  status must be re-verified against the live project rather than assumed closed.
- **Dead surface removed from the living rules:** the push-preview rules, widget
  snapshot encryption, sealed-row wording and E2EE roadmap references in
  `PROJECT_RULES.md`, `README.md` and `supabase/README.md` were rewritten to describe
  the plaintext behaviour in the same change that added this ADR.
- **Historical records stay:** superseded ADRs keep their original text under a
  superseded banner; applied Supabase migrations are immutable history and are not
  edited; dated QA runs and `tools/verify-mls-*` scripts remain as evidence about the
  removed design (see `docs/qa.md`). None of them describe current behaviour.

## Reintroducing E2EE later

A future return to end-to-end encryption is a new programme, not a flag flip: it needs
a protocol-selection ADR (the OpenMLS choice in ADR 0064 was never integrated and must
not be treated as current), schema and client migrations in both directions if
plaintext history already exists, notification/widget behaviour re-decided for sealed
rows, and fresh evidence gates in `product-claims-policy.md` before any claim ships.

## Addendum (2026-12-27): documentation cleanup

Later the same day the documentation tree was consolidated (see `DOCUMENTATION.md` at the
repository root): the fully superseded ADRs (0048, 0050, 0051, 0052, 0056, 0057, 0059, 0060, 0064, 0065, 0066, 0067, 0068, 0075, 0076, 0077, 0078, 0079, 0082, 0083, 0084, 0085, 0086) were deleted — their numbers and
titles stay listed in `docs/adr/README.md`, and the full texts remain in git history. Dated QA
runbooks and review notes were replaced by the single distilled `docs/qa.md`; the two incident
records were distilled into `docs/security/incidents.md`; and the stale MLS-era gates in `tools/`
(were already failing against the plaintext tree, or verified only the immutable migration
history of the removed design) were deleted. This overrides the earlier statement above that
dated QA runs and `tools/verify-mls-*` scripts remain as evidence.
