# Exported Room schemas

Room 3 writes a compiler-produced JSON file for each schema version at
`com.metoly.metochat.core.database.MetoDatabase/<version>.json`. The plugin's
`schemaDirectory("$projectDir/schemas")` and `MetoDatabase(exportSchema = true)` are already
configured. `MetoDatabase.VERSION` is currently **21**.

**Status (updated 2026-11-09, owner export `2b6411e`): 21 exports are committed.** Versions
1–14 and 16–21 are present, plus an unexplained `23.json`. Two discrepancies remain open:

- **`15.json` is missing.** Version 15 is a real intermediate step, not a numbering gap:
  `MIGRATION_14_15` adds `messages.mentions_json TEXT` and `MIGRATION_15_16` adds
  `conversations.last_message_mentions_me`. The full-history check therefore still fails.
  Recovery: P00-107.
- **`23.json` is outside the source history.** `MetoDatabase.VERSION` is 21 and no migration
  targets 22 or 23. The file is genuinely different from `21.json` — it adds
  `conversations.peer_mls_join_delivery_order` and `peer_mls_read_delivery_order`, columns that
  exist nowhere in this commit's Kotlin sources — so it was produced from a different source
  state, not copied and renumbered. Provenance: P00-108. **Do not renumber it to 22 or 21.**

The current version is verified: `python3 tools/verify-room-schemas.py --current-only` passes, and
`21.json`'s 14 tables match the `@Entity` declarations in the source exactly, with no MLS columns.
All 21 files passed an integrity sweep (version matches filename, `identityHash` matches its
`room_master_table` INSERT, no duplicate hashes).

This README is not a schema export. Do not create JSON or identity hashes by hand: Room uses the
generated schema to validate database upgrades.

## Export the current version

On a machine with a working JDK, Gradle dependency repositories and the project's Android SDK
configuration, run from the repository root:

```bash
./gradlew :core:database:kspKotlinJvm
# The Room processor should now have written
# core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/21.json
git add core/database/schemas
python3 tools/verify-room-schemas.py --current-only
```

Inspect the generated JSON in review. A current-source build exports **21.json only**; it does
**not** recreate versions 1–20. `python3 tools/verify-room-schemas.py` (without the flag) requires
the entire tracked 1–21 history and must remain a release gate until it passes.

## Restore historical versions

Recover each prior version's original, compiler-generated JSON from a trusted build/artifact or
build the source at the exact commit where that database version was current. Preserve those
exports unchanged; running today's version-21 entities under an older version number or editing
`database.version`/`identityHash` would produce invalid migration references. Do not claim a
version's migration was validated if its original schema cannot be recovered.

If the product explicitly decides that no older local database must be supported because no
build was ever distributed, record that release decision and choose a clean-start baseline in a
separate review. Do **not** silently delete migrations or the outbox: offline messages, stickers,
and drafts may exist on development devices even without a public release.

## What the export already unlocked (P00-109)

`tools/verify-migration-schemas.py` now compares each migration's declared `ADD COLUMN` delta against
the delta between consecutive exports — name, affinity, `NOT NULL`, and `DEFAULT`, in both directions.
13 ALTER-only migrations (29 columns) agree exactly. 5 table-rebuild migrations are **skipped** (column
arithmetic cannot model copy-and-drop) and `14→15` / `15→16` are **blocked** by the missing `15.json`.
Those 7 are not verified by that tool; the `MigrationTestHelper` work below is still what covers them.

## What the JSON unlocks

After real historical schemas are committed, add a Room `MigrationTestHelper` test using the
`room3-testing` artifact and a file-backed bundled SQLite driver. Open a version-16 database,
insert an outbox row and sticker pack, migrate to 21, and let Room validate the full resulting
schema and identity hash against the generated exports. The existing
`core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt` only exercises a subset of
migration SQL and checks that the migration chain has no gaps; it does **not** validate complete
Room schemas. Gate future version bumps on exporting and reviewing a new JSON plus running the
schema/migration tests.
