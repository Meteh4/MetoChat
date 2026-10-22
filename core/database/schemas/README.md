# Exported Room schemas

Room's processor writes one JSON file per schema version here, into
`com.metoly.metochat.core.database.MetoDatabase/<version>.json`. The directory is configured in
`core/database/build.gradle.kts` (`room3 { schemaDirectory("$projectDir/schemas") }`) and
`MetoDatabase` has `exportSchema = true`, so a build produces them.

**They are not committed yet.** No build has run on a machine with a Gradle + Maven repository cache
since the database reached version 18 (`MIGRATION_17_18`, server-side link previews — ADR 0045), so
`18.json` (and every earlier version) is missing. Reviews
`docs/reviews/2026-10-22-sticker-backup-sync-analysis.md` (B-4) and
`docs/reviews/2026-10-23-link-previews-analysis.md` (§5) record this one-command export step.

## What to do on the first machine with a JDK

```bash
./gradlew :core:database:assemble          # or :core:database:kspKotlinJvm
git add core/database/schemas
```

Commit every generated file exactly as produced — they are the reference Room validates migrations
against, and rewriting one by hand invalidates it. Do not add `*` excludes that keep them out of Git:
`PROJECT_RULES.md` §8.8 and the module's KDoc both say the schemas are part of the repository.

## What the JSON unlocks

A `MigrationTestHelper` test that opens version 16, inserts a pack and a sticker, runs
`MIGRATION_16_17`, and lets Room validate the result against `17.json`. The skeleton (room3's
`room3-testing` artifact, a file-backed `BundledSQLiteDriver`, and the schema path pointing here):

```kotlin
val helper = MigrationTestHelper(
    schemaDirectoryPath = "core/database/schemas",
    driver = BundledSQLiteDriver(),
    databaseClass = MetoDatabase::class,
    databaseFactory = { error("not used by runMigrationsAndValidate") },
)
val connection = helper.createDatabase(MetoDatabase.FILE_NAME, 16)
connection.execSQL("INSERT INTO `sticker_packs` (`id`, `name`, ...) VALUES (...)")
connection.close()
val migrated = helper.runMigrationsAndValidate(
    name = MetoDatabase.FILE_NAME,
    version = 17,
    migrations = arrayOf(MetoDatabaseMigrations.MIGRATION_16_17),
)
```

Until then, `core/database/src/commonTest/.../MetoDatabaseMigrationTest.kt` keeps the two failures
that do not need a schema from slipping through: a version bump with no migration, and a migration
whose SQL does not preserve the rows it promises to keep.
