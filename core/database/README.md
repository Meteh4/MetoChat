# The local database: what is sealed, what is visible, and how a schema moves

**Written 2026-11-12 (P01-041).** This file answers two questions a developer has when they open a local database dump: *which of these bytes are encrypted* and *what
does an upgrade or downgrade do to them*. It does not replace `docs/security/p01-secret-inventory.md` (the per-secret inventory with its roadmap boxes) or
`docs/security/message-cache-policy.md` (what each surface holds); it is the map, and those are the details.

`MetoDatabase.VERSION` is **24** and `exportSchema = true`; the exports live next to this file and are described in `schemas/README.md`. Version 24 adds the durable MLS receive journal (`mls_commit_journal`) through `MIGRATION_23_24`; it does not rewrite the version-23 incoming-event or dedupe rows.

## What is sealed, and what a dump shows

| table | sealed | visible locally |
|---|---|---|
| `metadata` | every `vault:` row — E2EE identity, trust list, group sender keys, member pins, the record master key — sealed through the vault, addressed inside `vault/<owner>/<installation>/` | nothing of those values. `vault.migration:` markers say only *pending* or *complete*; `crypto:` rows are **legacy plaintext**, deleted as each class migrates |
| `messages` | `content_json` for a sealed message is the `MessageContent.Encrypted` (ciphertext and nonce only); beside it, the quote and the link preview as of P01-018 | sender id, conversation id, timestamps, reactions, mentions, the star flag. A **plaintext conversation** is stored as typed — a product choice, not an oversight |
| `composer_drafts` | the draft text, with its quote inside the same sealed payload (P01-015) | conversation id and the timestamp |
| `outbox` | the pending payload — content, delivery and error together, bound to the owner and the client id (P01-016) | client id, conversation id, timestamp; `content_json` holds the sealed bytes |
| `mls_storage_records` | the P01 protected-record envelope, authenticated by owner, label, key, schema generation and envelope version | owner/label/key namespace, item index and schema generation; no OpenMLS plaintext |
| `mls_incoming_events` | the MLS ciphertext and authenticated-data bytes are authenticated by the MLS protocol boundary before release; no plaintext column exists | owner, binary group id, canonical/conversation ids, event kind and epoch; ciphertext/AAD remain bytes |
| `mls_dedupe_markers` | the digest is not plaintext content, and the owner/group/canonical identity is scoped to the local authenticated account | owner, binary group id, canonical id and 32-byte digest |
| `mls_commit_journal` | ciphertext and authenticated-data bytes are retained as the encrypted receive intent; state digests are not message plaintext | owner, local device/group/canonical identity, event metadata, phase, timestamps and state/content digests; no plaintext or serialized MLS state snapshot |
| `conversations`, `friends`, `groups`, `profiles`, `paging_states`, sticker and notification tables | not sealed | titles, names, cursors, preferences. Who a device talks to is visible in a dump; nothing here claims otherwise |

Files on disk are separate: the sealed media objects and their keys are covered by the P01 media boxes, and the plaintext scratch, cache and export directories by
theirs. A dump of the *database* is what this table describes.

## Upgrade: no destructive path

An upgrade must fail loudly rather than delete rows. `createMetoDatabase()` registers `MetoDatabaseMigrations.ALL` and does **not** fall back to a destructive path on
upgrade: a missing or failing migration fails in development and in a migration test instead of silently dropping a queued message or a sticker whose only copy is
the local file (ADR 0012).

## Downgrade: no destructive path either

A newer schema may hold data this build has no column for, so a downgrade is the one case the app cannot migrate honestly. It used to call
`fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)`, which **recreated** the database and lost the rows a user cannot get back. **P01-036 removed that
call** (2026-11-12): `createMetoDatabase()` now configures migrations and nothing else, so an unsupported downgrade fails instead of erasing.

What a failing downgrade looks like **today**: Room throws on the first query — visible, and not silent data loss, but not yet a screen. **P01-037** is what turns it
into a typed `LocalDatabaseState.Incompatible` that the app can show and offer recovery from, and **P01-049** is the manual check on a disposable installation that
the refusal really happens and the original file is intact in a preserved copy. Until P01-037 lands, the honest statement is: *the app will not delete the data, and it
will also not yet explain itself.*

## Any entity change: the manual checklist

This is deliberately a review checklist and **not a CI job** (P01-038's acceptance): the export is committed only after a human has read it.

1. Change the entity, bump `MetoDatabase.VERSION`, and add a `Migration` for the step in `MetoDatabaseMigrations.kt` — never rely on the destructive fallback.
2. Run `./gradlew :core:database:kspKotlinJvm` and commit the new `<version>.json` that Room writes.
3. Read the generated JSON in the diff: a new column's affinity, `NOT NULL` and `DEFAULT` must match the entity exactly.
4. Run `python3 tools/verify-room-schemas.py --current-only` and `python3 tools/verify-migration-schemas.py`.
5. Exercise the migration in `core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt`, and say in the commit which rows the upgrade must keep.
6. If the change touches a sealed column, update `docs/security/p01-secret-inventory.md` in the same commit.

## Historical gaps that cannot be reconstructed

These are decisions, not missing work:

- **`15.json` is missing.** Version 15 was a real intermediate step (`MIGRATION_14_15` adds `messages.mentions_json`), so the full-history check cannot pass.
  Recovery is tracked as P00-107; nothing is hand-written in the meantime.
- **`23.json` is the real version-23 export** for the incoming MLS event and dedupe tables (P03-027). It is preserved unchanged; version 24 adds the journal through a real 23 → 24 migration.

The missing `15.json` is recorded in `schemas/README.md` with the reasoning and is not papered over with a hand-made export. The new `24.json` must likewise be compiler-produced and human-reviewed.
