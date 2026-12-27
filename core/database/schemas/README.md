# Exported Room schemas

Room 3 writes a compiler-produced JSON file for each schema version at
`com.metoly.metochat.core.database.MetoDatabase/<version>.json`. The plugin's
`schemaDirectory("$projectDir/schemas")` and `MetoDatabase(exportSchema = true)` are already
configured. `MetoDatabase.VERSION` is currently **25**: version 23 contains the atomic incoming
MLS event/dedupe tables, version 24 adds the durable MLS receive journal, and version 25
(plaintext messaging) drops the MLS tables and the sealed-message columns.

**Status: exports committed for versions 1–14 and 16–25.** Version 25 (plaintext messaging:
the MLS tables and sealed-message columns are dropped, ADR 0087) is committed as `25.json`.
Do not hand-write exports: Room regenerates them, identity hash included, on the next compiler build.
One historical discrepancy remains open:


- **`15.json` is missing.** Version 15 is a real intermediate step, not a numbering gap:
  `MIGRATION_14_15` adds `messages.mentions_json TEXT` and `MIGRATION_15_16` adds
  `conversations.last_message_mentions_me`. The full-history check therefore still fails.
  Recovery: P00-107.

`23.json` is the valid compiler export for the version-23 incoming-event and dedupe tables. It is
preserved unchanged. The journal is not added to the old 22 → 23 migration: devices that already
opened version 23 receive it through the explicit `MIGRATION_23_24` upgrade.

`23.json` was owner-generated and reviewed for P03-027; `25.json` is the current-version export.
The current-schema verifier can pass on this set; the full-history verifier still cannot, for the
missing `15.json` alone. Do not hand-write a JSON export or identity hash.

## The manual checklist, in one place (P01-038)

Every entity change is reviewed by a human before its export is committed; this is not a CI job. The list lives in `core/database/README.md` under *Any entity
change*, and it is the same six steps every time: change the entity, bump `VERSION`, write the `Migration`, run `kspKotlinJvm`, read the generated JSON in the diff,
run both verifier scripts, and exercise the migration in `MetoDatabaseMigrationTest`. A change that touches message-content storage also updates
`core/database/README.md` and `docs/security/message-cache-policy.md` in the same commit.

This README is not a schema export. Do not create JSON or identity hashes by hand: Room uses the
generated schema to validate database upgrades.

## Export the current version

On a machine with a working JDK, Gradle dependency repositories and the project's Android SDK
configuration, run from the repository root:

```bash
./gradlew :core:database:kspKotlinJvm
# The Room processor should now have written
# core/database/schemas/com.metoly.metochat.core.database.MetoDatabase/25.json
git add core/database/schemas
python3 tools/verify-room-schemas.py --current-only
python3 tools/verify-migration-schemas.py
```

Inspect the generated JSON in review. A current-source build exports **25.json only**; it does
**not** recreate versions 1–24. `python3 tools/verify-room-schemas.py` (without the flag) requires
the entire tracked 1–25 history and must remain a release gate until it passes. The full-history
check is expected to retain the separate missing `15.json` finding.

## Restore historical versions

Recover each prior version's original, compiler-generated JSON from a trusted build/artifact or
build the source at the exact commit where that database version was current. Preserve those
exports unchanged; running today's entities under an older version number or editing
`database.version`/`identityHash` would produce invalid migration references. Do not claim a
version's migration was validated if its original schema cannot be recovered.

If the product explicitly decides that no older local database must be supported because no build
was ever distributed, record that release decision and choose a clean-start baseline in a separate
review. Do **not** silently delete migrations or the outbox: offline messages, stickers, and drafts
may exist on development devices even without a public release.

## What the exports unlock

`tools/verify-migration-schemas.py` compares each migration's declared `ADD COLUMN` delta against
the delta between consecutive exports. Table-creation migrations such as 21 → 22, 22 → 23, and
23 → 24 are reported as rebuild/skipped for that static column arithmetic; the direct
`MetoDatabaseMigrationTest` exercises their SQL and checks that the migration chain has no gaps.
Neither script replaces a full Room migration test or human review of the generated export.
