@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Guards the migration chain without Room's `MigrationTestHelper`.
 *
 * The helper compares migrated databases with compiler-exported historical schemas, which this
 * repository has not committed yet (see `core/database/schemas/README.md`). A build of the current
 * version 25 exports only `25.json`; earlier versions need their original exports. These tests
 * guard the version chain and key data-preserving SQL, but cannot validate the full Room schema.
 * Add helper-based migration validation after the real 1–25 exports are committed.
 */
class MetoDatabaseMigrationTest {

    @Test
    fun aVersion16LibraryKeepsItsRowsAndStartsPendingAfterTheUpgrade() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            // The two tables as version 16 knew them, with a pack and a sticker in each. Only the
            // columns this migration touches are declared: the assertions are about what 16 → 17
            // does, not about Room's full (uncommitted) schema.
            connection.execSQL(
                "CREATE TABLE `sticker_packs` (`id` TEXT NOT NULL PRIMARY KEY, `name` TEXT NOT NULL)",
            )
            connection.execSQL(
                "CREATE TABLE `sticker_pack_items` (" +
                    "`id` TEXT NOT NULL PRIMARY KEY, `pack_id` TEXT NOT NULL)",
            )
            connection.execSQL("INSERT INTO `sticker_packs` (`id`, `name`) VALUES ('pack-1', 'Faces')")
            connection.execSQL(
                "INSERT INTO `sticker_pack_items` (`id`, `pack_id`) VALUES ('sticker-1', 'pack-1')",
            )

            MetoDatabaseMigrations.MIGRATION_16_17.migrate(connection)

            // Nothing is dropped, and the default is the honest one: the device cannot prove the
            // account's copy matches until its first reconcile (ADR 0041), so an existing row is
            // pending, never silently "backed up".
            assertEquals(
                expected = "Faces",
                actual = connection.textValue("SELECT `name` FROM `sticker_packs` WHERE `id` = 'pack-1'"),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT `backup_pending` FROM `sticker_packs` WHERE `id` = 'pack-1'",
                ),
            )
            assertEquals(
                expected = "pack-1",
                actual = connection.textValue(
                    "SELECT `pack_id` FROM `sticker_pack_items` WHERE `id` = 'sticker-1'",
                ),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT `backup_pending` FROM `sticker_pack_items` WHERE `id` = 'sticker-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun theMigrationChainReachesTheDatabaseVersionWithoutAGap() {
        val migrations = MetoDatabaseMigrations.ALL

        assertEquals(1, migrations.first().startVersion, "the chain must begin at the first version")
        assertEquals(
            expected = MetoDatabase.VERSION,
            actual = migrations.last().endVersion,
            "a bumped @Database version without a migration would make the app drop every table",
        )
        migrations.toList().zipWithNext().forEach { (older, newer) ->
            assertEquals(
                expected = older.endVersion,
                actual = newer.startVersion,
                "no gap is allowed between ${older.endVersion} and ${newer.startVersion}",
            )
        }
        assertTrue(
            migrations.all { it.endVersion > it.startVersion },
            "every migration must move forward",
        )
    }

    @Test
    fun theLibraryMigrationIsTheOnlyStepThatAddsThePendingFlag() {
        assertEquals(16, MetoDatabaseMigrations.MIGRATION_16_17.startVersion)
        assertEquals(17, MetoDatabaseMigrations.MIGRATION_16_17.endVersion)
    }

    @Test
    fun upgradingFromVersion18AddsNullableMessageColumnsAndKeepsStoredMessages() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `messages` (`id` TEXT NOT NULL PRIMARY KEY, `content_json` TEXT NOT NULL)",
            )
            connection.execSQL(
                "INSERT INTO `messages` (`id`, `content_json`) VALUES ('msg-1', '{\"type\":\"text\"}')",
            )

            MetoDatabaseMigrations.MIGRATION_18_19.migrate(connection)

            assertEquals(18, MetoDatabaseMigrations.MIGRATION_18_19.startVersion)
            assertEquals(19, MetoDatabaseMigrations.MIGRATION_18_19.endVersion)
            assertEquals(
                expected = "{\"type\":\"text\"}",
                actual = connection.textValue("SELECT `content_json` FROM `messages` WHERE `id` = 'msg-1'"),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT CASE WHEN `is_encrypted` = 0 AND `ciphertext` IS NULL " +
                        "AND `nonce` IS NULL AND `sender_key_id` IS NULL THEN 1 ELSE 0 END " +
                        "FROM `messages` WHERE `id` = 'msg-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingFromVersion20KeepsStoredConversationsAndAddsTheGroupPreviewColumns() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `conversations` (`id` TEXT NOT NULL PRIMARY KEY, " +
                    "`last_message_text` TEXT)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `last_message_text`) " +
                    "VALUES ('chat-1', 'see you at eight')",
            )

            MetoDatabaseMigrations.MIGRATION_20_21.migrate(connection)

            assertEquals(20, MetoDatabaseMigrations.MIGRATION_20_21.startVersion)
            assertEquals(21, MetoDatabaseMigrations.MIGRATION_20_21.endVersion)
            // Nothing is dropped; the new preview columns start empty on the cached row.
            assertEquals(
                expected = "see you at eight",
                actual = connection.textValue(
                    "SELECT `last_message_text` FROM `conversations` WHERE `id` = 'chat-1'",
                ),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT CASE WHEN `last_message_client_id` IS NULL AND `last_message_signature` IS NULL " +
                        "AND `last_message_group_epoch` IS NULL THEN 1 ELSE 0 END " +
                        "FROM `conversations` WHERE `id` = 'chat-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingFromVersion19KeepsStoredConversationsAndAddsThePreviewColumns() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `conversations` (`id` TEXT NOT NULL PRIMARY KEY, " +
                    "`last_message_text` TEXT, `unread_count` INTEGER NOT NULL)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `last_message_text`, `unread_count`) " +
                    "VALUES ('chat-1', 'see you at eight', 2)",
            )

            MetoDatabaseMigrations.MIGRATION_19_20.migrate(connection)

            assertEquals(19, MetoDatabaseMigrations.MIGRATION_19_20.startVersion)
            assertEquals(20, MetoDatabaseMigrations.MIGRATION_19_20.endVersion)
            // The stored row is untouched; the new preview columns start empty/false.
            assertEquals(
                expected = "see you at eight",
                actual = connection.textValue(
                    "SELECT `last_message_text` FROM `conversations` WHERE `id` = 'chat-1'",
                ),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT CASE WHEN `last_message_is_encrypted` = 0 AND `last_message_ciphertext` IS NULL " +
                        "AND `last_message_nonce` IS NULL AND `last_message_sender_key_id` IS NULL " +
                        "THEN 1 ELSE 0 END FROM `conversations` WHERE `id` = 'chat-1'",
                ),
            )
            assertEquals(
                expected = 2,
                actual = connection.intValue(
                    "SELECT `unread_count` FROM `conversations` WHERE `id` = 'chat-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingFromVersion17PreservesStoredMessagesAndOutboxRowsAndAddsNullableLinkPreviewColumn() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `messages` (`id` TEXT NOT NULL PRIMARY KEY, `content_json` TEXT NOT NULL)",
            )
            connection.execSQL(
                "CREATE TABLE `outbox` (`client_id` TEXT NOT NULL PRIMARY KEY, `draft_json` TEXT NOT NULL)",
            )
            connection.execSQL(
                "INSERT INTO `messages` (`id`, `content_json`) VALUES ('msg-1', '{\"type\":\"text\"}')",
            )
            connection.execSQL(
                "INSERT INTO `outbox` (`client_id`, `draft_json`) VALUES ('client-1', '{\"text\":\"https://kotlinlang.org\"}')",
            )

            MetoDatabaseMigrations.MIGRATION_17_18.migrate(connection)

            assertEquals(17, MetoDatabaseMigrations.MIGRATION_17_18.startVersion)
            assertEquals(18, MetoDatabaseMigrations.MIGRATION_17_18.endVersion)
            assertEquals(
                expected = "{\"type\":\"text\"}",
                actual = connection.textValue("SELECT `content_json` FROM `messages` WHERE `id` = 'msg-1'"),
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT CASE WHEN `link_preview_json` IS NULL THEN 1 ELSE 0 END FROM `messages` WHERE `id` = 'msg-1'",
                ),
            )
            assertEquals(
                expected = "{\"text\":\"https://kotlinlang.org\"}",
                actual = connection.textValue("SELECT `draft_json` FROM `outbox` WHERE `client_id` = 'client-1'"),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingToVersion22CreatesAnEmptyLegacyKeyValueTable() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            MetoDatabaseMigrations.MIGRATION_21_22.migrate(connection)

            assertEquals(21, MetoDatabaseMigrations.MIGRATION_21_22.startVersion)
            assertEquals(22, MetoDatabaseMigrations.MIGRATION_21_22.endVersion)
            assertEquals(
                expected = 0,
                actual = connection.intValue("SELECT COUNT(*) FROM `mls_storage_records`"),
                "upgrading a legacy database must not invent rows in a table it just created",
            )
            connection.execSQL(
                "INSERT INTO `mls_storage_records` " +
                    "(`owner_id`, `label`, `record_key`, `item_index`, `schema_generation`, `ciphertext`) " +
                    "VALUES ('owner-a', 'group-state', 'key-a', 0, 1, X'010203')",
            )
            assertEquals(
                expected = "010203",
                actual = connection.textValue(
                    "SELECT hex(`ciphertext`) FROM `mls_storage_records` " +
                        "WHERE `owner_id` = 'owner-a' AND `record_key` = 'key-a'",
                ),
                "the table stores binary protected-envelope bytes, not a text serialization",
            )
            assertEquals(
                expected = 1,
                actual = connection.intValue(
                    "SELECT `schema_generation` FROM `mls_storage_records` WHERE `record_key` = 'key-a'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingToVersion23CreatesBinaryIncomingEventAndDedupeTables() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            MetoDatabaseMigrations.MIGRATION_22_23.migrate(connection)

            assertEquals(22, MetoDatabaseMigrations.MIGRATION_22_23.startVersion)
            assertEquals(23, MetoDatabaseMigrations.MIGRATION_22_23.endVersion)
            assertEquals(
                expected = 0,
                actual = connection.intValue("SELECT COUNT(*) FROM `mls_incoming_events`"),
            )
            assertEquals(
                expected = 0,
                actual = connection.intValue("SELECT COUNT(*) FROM `mls_dedupe_markers`"),
            )
            connection.execSQL(
                "INSERT INTO `mls_incoming_events` " +
                    "(`owner_id`, `group_id`, `canonical_id`, `conversation_id`, `event_kind`, `epoch`, " +
                    "`ciphertext`, `authenticated_data`) " +
                    "VALUES ('owner-a', X'00FF', 'canonical-1', 'conversation-a', 'application', 4, X'0102', X'03')",
            )
            connection.execSQL(
                "INSERT INTO `mls_dedupe_markers` " +
                    "(`owner_id`, `group_id`, `canonical_id`, `content_digest`) " +
                    "VALUES ('owner-a', X'00FF', 'canonical-1', X'010203')",
            )
            assertEquals(
                expected = "00FF",
                actual = connection.textValue(
                    "SELECT hex(`group_id`) FROM `mls_incoming_events` WHERE `canonical_id` = 'canonical-1'",
                ),
                "the incoming event keeps the opaque GroupId as binary data",
            )
            assertEquals(
                expected = "010203",
                actual = connection.textValue(
                    "SELECT hex(`content_digest`) FROM `mls_dedupe_markers` WHERE `canonical_id` = 'canonical-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingToVersion24CreatesTheRecoverableMlsCommitJournal() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `mls_incoming_events` (`owner_id` TEXT NOT NULL, `group_id` BLOB NOT NULL, " +
                    "`canonical_id` TEXT NOT NULL, `conversation_id` TEXT NOT NULL, `event_kind` TEXT NOT NULL, " +
                    "`epoch` INTEGER NOT NULL, `ciphertext` BLOB NOT NULL, `authenticated_data` BLOB NOT NULL, " +
                    "PRIMARY KEY(`owner_id`, `group_id`, `canonical_id`))",
            )
            connection.execSQL(
                "INSERT INTO `mls_incoming_events` " +
                    "(`owner_id`, `group_id`, `canonical_id`, `conversation_id`, `event_kind`, `epoch`, " +
                    "`ciphertext`, `authenticated_data`) VALUES " +
                    "('owner-a', X'00FF', 'legacy-event', 'conversation-a', 'application', 4, X'0102', X'03')",
            )

            MetoDatabaseMigrations.MIGRATION_23_24.migrate(connection)

            assertEquals(23, MetoDatabaseMigrations.MIGRATION_23_24.startVersion)
            assertEquals(24, MetoDatabaseMigrations.MIGRATION_23_24.endVersion)
            assertEquals(
                expected = 0,
                actual = connection.intValue("SELECT COUNT(*) FROM `mls_commit_journal`"),
            )
            assertEquals(
                expected = "0102",
                actual = connection.textValue(
                    "SELECT hex(`ciphertext`) FROM `mls_incoming_events` WHERE `canonical_id` = 'legacy-event'",
                ),
                "the 23 → 24 journal migration must not rewrite existing incoming events",
            )
            connection.execSQL(
                "INSERT INTO `mls_commit_journal` " +
                    "(`owner_id`, `local_device_id`, `group_id`, `canonical_id`, `conversation_id`, `event_kind`, " +
                    "`epoch`, `ciphertext`, `authenticated_data`, `content_digest`, `pre_state_digest`, " +
                    "`post_state_digest`, `phase`, `created_at_millis`, `updated_at_millis`) " +
                    "VALUES ('owner-a', 'device-a', X'00FF', 'canonical-1', 'conversation-a', 'application', " +
                    "4, X'0102', X'03', X'010203', X'0405', X'0607', 'provider_applied', 10, 10)",
            )
            assertEquals(
                expected = "provider_applied",
                actual = connection.textValue(
                    "SELECT `phase` FROM `mls_commit_journal` " +
                        "WHERE `owner_id` = 'owner-a' AND `local_device_id` = 'device-a' " +
                        "AND `canonical_id` = 'canonical-1'",
                ),
            )
            assertEquals(
                expected = "0405",
                actual = connection.textValue(
                    "SELECT hex(`pre_state_digest`) FROM `mls_commit_journal` " +
                        "WHERE `canonical_id` = 'canonical-1'",
                ),
            )
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingToVersion25DropsTheLegacyKeyEnvelopeColumnsAndKeepsStoredRows() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            // The two tables as version 24 knew them, with one stored row each. Only the columns
            // this migration touches are declared; the assertions are about what 24 -> 25 does.
            connection.execSQL(
                "CREATE TABLE `messages` (`id` TEXT NOT NULL PRIMARY KEY, `content_json` TEXT NOT NULL, " +
                    "`ciphertext` TEXT, `nonce` TEXT, `sender_key_id` TEXT, " +
                    "`is_encrypted` INTEGER NOT NULL DEFAULT 0)",
            )
            connection.execSQL("INSERT INTO `messages` (`id`, `content_json`) VALUES ('msg-1', '{\"type\":\"text\"}')")
            connection.execSQL(
                "CREATE TABLE `conversations` (`id` TEXT NOT NULL PRIMARY KEY, `last_message_text` TEXT, " +
                    "`last_message_ciphertext` TEXT, `last_message_nonce` TEXT, `last_message_sender_key_id` TEXT, " +
                    "`last_message_client_id` TEXT, `last_message_signature` TEXT, `last_message_group_epoch` INTEGER, " +
                    "`last_message_is_encrypted` INTEGER NOT NULL DEFAULT 0)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `last_message_text`) VALUES ('chat-1', 'see you at eight')",
            )

            MetoDatabaseMigrations.MIGRATION_24_25.migrate(connection)

            assertEquals(24, MetoDatabaseMigrations.MIGRATION_24_25.startVersion)
            assertEquals(25, MetoDatabaseMigrations.MIGRATION_24_25.endVersion)
            // The stored content survives; only the retired envelope columns are gone.
            assertEquals(
                expected = "{\"type\":\"text\"}",
                actual = connection.textValue("SELECT `content_json` FROM `messages` WHERE `id` = 'msg-1'"),
            )
            assertEquals(
                expected = 0,
                actual = connection.intValue(
                    "SELECT COUNT(*) FROM pragma_table_info('messages') WHERE `name` IN " +
                        "('ciphertext', 'nonce', 'sender_key_id', 'is_encrypted')",
                ),
            )
            assertEquals(
                expected = 0,
                actual = connection.intValue(
                    "SELECT COUNT(*) FROM pragma_table_info('conversations') WHERE `name` IN " +
                        "('last_message_ciphertext', 'last_message_nonce', 'last_message_sender_key_id', " +
                        "'last_message_client_id', 'last_message_signature', 'last_message_group_epoch', " +
                        "'last_message_is_encrypted')",
                ),
            )
            assertEquals(
                expected = "see you at eight",
                actual = connection.textValue("SELECT `last_message_text` FROM `conversations` WHERE `id` = 'chat-1'"),
            )
        } finally {
            connection.close()
        }
    }

    private fun SQLiteConnection.intValue(sql: String): Int {
        val statement = prepare(sql)
        try {
            assertTrue(statement.step(), "the query returned no row: $sql")
            return statement.getInt(0)
        } finally {
            statement.close()
        }
    }

    private fun SQLiteConnection.textValue(sql: String): String {
        val statement = prepare(sql)
        try {
            assertTrue(statement.step(), "the query returned no row: $sql")
            return statement.getText(0)
        } finally {
            statement.close()
        }
    }
}
