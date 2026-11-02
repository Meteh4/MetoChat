# Exported Room schemas

Room 3 writes a compiler-produced JSON file for each schema version at
`com.metoly.metochat.core.database.MetoDatabase/<version>.json`. The plugin's
`schemaDirectory("$projectDir/schemas")` and `MetoDatabase(exportSchema = true)` are already
configured. `MetoDatabase.VERSION` is currently **23**.

**Status: no schema JSON is committed.** This README is not a schema export. Do not create JSON
or identity hashes by hand: Room uses the generated schema to validate database upgrades.

## Export the current version

On a machine with a working JDK, Gradle dependency repositories and the project's Android SDK
configuration, run from the repository root:

```bash
./gradlew :core:database:kspKotlinJvm
# The Room processor should now have written
# core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/23.json
git add core/database/schemas
python3 tools/verify-room-schemas.py --current-only
```

Inspect the generated JSON in review. A current-source build exports **23.json only**; it does
**not** recreate versions 1–22. `python3 tools/verify-room-schemas.py` (without the flag) requires
the entire tracked 1–23 history and must remain a release gate until it passes.

## Restore historical versions

Recover each prior version's original, compiler-generated JSON from a trusted build/artifact or
build the source at the exact commit where that database version was current. Preserve those
exports unchanged; running today's version-23 entities under an older version number or editing
`database.version`/`identityHash` would produce invalid migration references. Do not claim a
version's migration was validated if its original schema cannot be recovered.

If the product explicitly decides that no older local database must be supported because no
build was ever distributed, record that release decision and choose a clean-start baseline in a
separate review. Do **not** silently delete migrations or the outbox: offline messages, stickers,
and drafts may exist on development devices even without a public release.

## What the JSON unlocks

After real historical schemas are committed, add a Room `MigrationTestHelper` test using the
`room3-testing` artifact and a file-backed bundled SQLite driver. Open a version-16 database,
insert an outbox row and sticker pack, migrate to 23, and let Room validate the full resulting
schema and identity hash against the generated exports. The existing
`core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt` only exercises a subset of
migration SQL and checks that the migration chain has no gaps; it does **not** validate complete
Room schemas. Gate future version bumps on exporting and reviewing a new JSON plus running the
schema/migration tests.
