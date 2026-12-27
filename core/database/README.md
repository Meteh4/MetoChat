# The local database: a plaintext cache, and how a schema moves

**Updated 2026-12-27 (ADR 0087).** This file answers two questions a developer has when they open a local database
dump: *what is in here* and *what does an upgrade or downgrade do to it*. It does not replace
`docs/security/p01-secret-inventory.md` (the per-secret inventory, written for the removed vault design) or
`docs/security/message-cache-policy.md` (what each surface holds); it is the map, and those are the details.

`MetoDatabase.VERSION` is **25** and `exportSchema = true`; the exports live next to this file and are described in
`schemas/README.md`. Version 25 (plaintext messaging, ADR 0087) drops the MLS tables
(`mls_storage_records`, `mls_incoming_events`, `mls_dedupe_markers`, `mls_commit_journal`) and the
`ciphertext` / `is_encrypted` / `last_message_*_is_encrypted` columns added by versions 19–24. There is
no vault, no sealed column and no E2EE key anywhere in the current schema.

## What a dump shows: everything, in plaintext

The local database is an offline cache of what the server returned for the signed-in user, plus the
work waiting for the network. Nothing in it is encrypted:

| table | what a dump shows |
|---|---|
| `metadata` | the owning account id and local state markers — no keys, no vault rows |
| `messages` | `content_json` is the plaintext `MessageContent` (text, media references, poll, location), plus the quote and link preview beside it; sender id, conversation id, timestamps, reactions, mentions, the star flag |
| `composer_drafts` | the draft text and its quoted reply, in plaintext columns (a pre-plaintext `sealed1:` row is legacy bytes the current build discards rather than reads — see `OfflineFirstComposerDraftRepository`) |
| `outbox` | the pending payload — content, delivery and error together, bound to the owner and the client id — as plaintext JSON; this is the row that has to survive a restart, so it is also the row most often on disk while the app is closed |
| `conversations`, `friends`, `groups`, `profiles`, `paging_states`, sticker and notification tables | titles, names, cursors, preferences, read cursors. Who a device talks to is visible in a dump; nothing here claims otherwise |

Files on disk are the same story: downloaded and kept media are plaintext files in app-private
storage (`filesDir/media`, cache downloads, outbox scratch work directories), covered by the media
lifecycle rules in `docs/security/message-cache-policy.md`'s current form. What protects all of it
is the platform sandbox and the sign-out/account-switch erasure (`LocalDataOwner`), not encryption —
the server holds the identical content. Until database v25, versions 19–24 stored sealed message
content and MLS provider rows; those exports and migrations are preserved unchanged as history
(see `schemas/README.md`), and a device that upgrades from them has the sealed columns dropped by
`MIGRATION_24_25` without rewriting the plaintext rows it already held.

## Upgrade: no destructive path

An upgrade must fail loudly rather than delete rows. `createMetoDatabase()` registers
`MetoDatabaseMigrations.ALL` and does **not** fall back to a destructive path on upgrade: a missing
or failing migration fails in development and in a migration test instead of silently dropping a
queued message or a sticker whose only copy is the local file (ADR 0012).

## Downgrade: no destructive path either

A newer schema may hold data this build has no column for, so a downgrade is the one case the app
cannot migrate honestly. It used to call `fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)`,
which **recreated** the database and lost the rows a user cannot get back. **P01-036 removed that
call** (2026-11-12): `createMetoDatabase()` now configures migrations and nothing else, so an
unsupported downgrade fails instead of erasing.

What a failing downgrade looks like **today**: the failure surfaces as a typed
`LocalDatabaseState` (incompatible / unreadable) and the app shows the blocking screen
(`LocalBlockedScreen` in `:shared`) explaining that nothing was deleted, instead of opening on an
empty database. The previous account's data is likewise only handed over after sign-out erasure
completes; an unfinished erase blocks with its own reason rather than mixing two accounts' rows.

## Any entity change: the manual checklist

This is deliberately a review checklist and **not a CI job** (P01-038's acceptance): the export is committed only after a human has read it.

1. Change the entity, bump `MetoDatabase.VERSION`, and add a `Migration` for the step in `MetoDatabaseMigrations.kt` — never rely on the destructive fallback.
2. Run `./gradlew :core:database:kspKotlinJvm` and commit the new `<version>.json` that Room writes.
3. Read the generated JSON in the diff: a new column's affinity, `NOT NULL` and `DEFAULT` must match the entity exactly.
4. Run `python3 tools/verify-room-schemas.py --current-only` and `python3 tools/verify-migration-schemas.py`.
5. Exercise the migration in `core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt`, and say in the commit which rows the upgrade must keep.
6. If the change touches message-content storage, update this file and `docs/security/message-cache-policy.md` in the same commit.

## Historical gaps that cannot be reconstructed

These are decisions, not missing work:

- **`15.json` is missing.** Version 15 was a real intermediate step (`MIGRATION_14_15` adds `messages.mentions_json`), so the full-history check cannot pass. Recovery is tracked as P00-107; nothing is hand-written in the meantime.
- **Versions 19–25 exports are preserved unchanged.** `19.json`–`24.json` describe the sealed/MLS schema of those versions; `25.json` is the plaintext schema. Neither is regenerated from today's entities.
