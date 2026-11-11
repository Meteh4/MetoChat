# Exported Room schemas

Room 3 writes a compiler-produced JSON file for each schema version at
`com.metoly.metochat.core.database.MetoDatabase/<version>.json`. The plugin's
`schemaDirectory("$projectDir/schemas")` and `MetoDatabase(exportSchema = true)` are already
configured. `MetoDatabase.VERSION` is currently **21**.

**Status (updated 2026-11-09): 20 exports are committed.** Versions 1–14 and 16–21 are present.
One discrepancy remains open:

- **`15.json` is missing.** Version 15 is a real intermediate step, not a numbering gap:
  `MIGRATION_14_15` adds `messages.mentions_json TEXT` and `MIGRATION_15_16` adds
  `conversations.last_message_mentions_me`. The full-history check therefore still fails.
  Recovery: P00-107.
**Resolved — `23.json` was removed (P00-108, owner decision 2026-11-09).** The owner identified it as
a leftover from an earlier experiment/branch, not intended schema work, and authorised removal. It
declared version 23 while `MetoDatabase.VERSION` is 21, and added
`conversations.peer_mls_join_delivery_order` and `peer_mls_read_delivery_order` — columns present
nowhere in this commit's Kotlin sources. It was **removed, never renumbered**: renumbering to 21 or 22
would have produced a schema that misrepresents the source history. No entity, migration, or `VERSION`
change accompanies the removal, because none was intended.

The exact producing commit was not identified and stays Unknown. The file is recoverable from git
history: blob `899ce981f7f2c484e4f62b3d89382153e18ffe45` (md5 `02372d79a03da6acc00f43bacf6f27ed`,
28,978 bytes), via
`git show c4cedc0:core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/23.json`.

After removal the full-history check fails for **one** reason only — the missing `15.json` — and the
out-of-range warning is gone. The verifier was not relaxed.

The current version is verified: `python3 tools/verify-room-schemas.py --current-only` passes, and
`21.json`'s 14 tables match the `@Entity` declarations in the source exactly, with no MLS columns.
All 20 remaining files passed an integrity sweep (version matches filename, `identityHash` matches its
`room_master_table` INSERT, no duplicate hashes).

## The manual checklist, in one place (P01-038)

Every entity change is reviewed by a human before its export is committed; this is not a CI job. The list lives in `core/database/README.md` under *Any entity
change*, and it is the same six steps every time: change the entity, bump `VERSION`, write the `Migration`, run `kspKotlinJvm`, read the generated JSON in the diff,
run both verifier scripts, and exercise the migration in `MetoDatabaseMigrationTest`. A change that touches a sealed column also updates
`docs/security/p01-secret-inventory.md` in the same commit.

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
