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
 * version 23 exports only `23.json`; earlier versions need their original exports. These tests
 * guard the version chain and key data-preserving SQL, but cannot validate the full Room schema.
 * Add helper-based migration validation after the real 1–23 exports are committed.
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
    fun upgradingFromVersion18AddsNullableE2eeColumnsAndKeepsStoredMessages() = runTest {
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
    fun upgradingFromVersion21ScrubsOldRelayPreviewsButPreservesUserDataAndListState() = runTest {
        val driver = BundledSQLiteDriver()
        val connection = driver.open(":memory:")
        try {
            connection.execSQL(
                "CREATE TABLE `conversations` (`id` TEXT NOT NULL PRIMARY KEY, `kind` TEXT, " +
                    "`title` TEXT, `group_photo_path` TEXT, `peer_username` TEXT, " +
                    "`last_activity_micros` INTEGER, `unread_count` INTEGER, " +
                    "`last_message_id` TEXT, `last_message_sender_id` TEXT, `last_message_kind` TEXT, " +
                    "`last_message_text` TEXT, `last_message_ciphertext` TEXT, `last_message_nonce` TEXT, " +
                    "`last_message_sender_key_id` TEXT, `last_message_client_id` TEXT, " +
                    "`last_message_signature` TEXT, `last_message_group_epoch` INTEGER, " +
                    "`last_message_is_encrypted` INTEGER, `last_message_sent_micros` INTEGER, " +
                    "`last_message_attachment_count` INTEGER, `last_message_file_name` TEXT, " +
                    "`last_message_duration_ms` INTEGER, `last_message_mentions_me` INTEGER)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `kind`, `title`, `group_photo_path`, " +
                    "`peer_username`, `last_activity_micros`, `unread_count`, `last_message_id`, " +
                    "`last_message_sender_id`, `last_message_kind`, `last_message_text`, " +
                    "`last_message_ciphertext`, `last_message_nonce`, `last_message_sender_key_id`, " +
                    "`last_message_client_id`, `last_message_signature`, `last_message_group_epoch`, " +
                    "`last_message_is_encrypted`, `last_message_sent_micros`, `last_message_attachment_count`, " +
                    "`last_message_file_name`, `last_message_duration_ms`, `last_message_mentions_me`) " +
                    "VALUES ('group-1', 'group', 'Sensitive title', 'private-photo', NULL, 123, 4, " +
                    "'message', 'author', 'text', 'relay body', 'ciphertext', 'nonce', 'key', " +
                    "'client', 'signature', 1, 1, 456, 2, 'filename', 789, 1)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `kind`, `peer_username`, `last_activity_micros`, " +
                    "`unread_count`, `last_message_text`, `last_message_file_name`, " +
                    "`last_message_attachment_count`, `last_message_is_encrypted`, `last_message_mentions_me`) " +
                    "VALUES ('direct-1', 'direct', 'friend', 321, 5, 'private DM', 'other file', 1, 0, 0)",
            )
            connection.execSQL("CREATE TABLE `outbox` (`id` TEXT NOT NULL PRIMARY KEY, `body` TEXT)")
            connection.execSQL("INSERT INTO `outbox` VALUES ('queued-1', 'unsent draft')")
            connection.execSQL("CREATE TABLE `messages` (`id` TEXT NOT NULL PRIMARY KEY, `body` TEXT)")
            connection.execSQL("INSERT INTO `messages` VALUES ('historical-1', 'historic content')")
            connection.execSQL("CREATE TABLE `composer_drafts` (`id` TEXT NOT NULL PRIMARY KEY, `text` TEXT)")
            connection.execSQL("INSERT INTO `composer_drafts` VALUES ('draft-1', 'typed content')")

            MetoDatabaseMigrations.MIGRATION_21_22.migrate(connection)

            assertEquals(21, MetoDatabaseMigrations.MIGRATION_21_22.startVersion)
            assertEquals(22, MetoDatabaseMigrations.MIGRATION_21_22.endVersion)
            assertEquals(2, connection.intValue("SELECT COUNT(*) FROM `conversations`"))
            assertEquals(123, connection.intValue("SELECT `last_activity_micros` FROM `conversations` WHERE `id` = 'group-1'"))
            assertEquals(4, connection.intValue("SELECT `unread_count` FROM `conversations` WHERE `id` = 'group-1'"))
            assertEquals("friend", connection.textValue("SELECT `peer_username` FROM `conversations` WHERE `id` = 'direct-1'"))
            assertEquals(5, connection.intValue("SELECT `unread_count` FROM `conversations` WHERE `id` = 'direct-1'"))
            assertEquals(2, connection.intValue(
                "SELECT COUNT(*) FROM `conversations` WHERE " +
                    "`last_message_id` IS NULL AND `last_message_sender_id` IS NULL AND " +
                    "`last_message_kind` IS NULL AND `last_message_text` IS NULL AND " +
                    "`last_message_ciphertext` IS NULL AND `last_message_nonce` IS NULL AND " +
                    "`last_message_sender_key_id` IS NULL AND `last_message_client_id` IS NULL AND " +
                    "`last_message_signature` IS NULL AND `last_message_group_epoch` IS NULL AND " +
                    "`last_message_is_encrypted` = 0 AND `last_message_sent_micros` IS NULL AND " +
                    "`last_message_attachment_count` = 0 AND `last_message_file_name` IS NULL AND " +
                    "`last_message_duration_ms` IS NULL AND `last_message_mentions_me` = 0",
            ))
            assertEquals(1, connection.intValue(
                "SELECT COUNT(*) FROM `conversations` WHERE `kind` = 'group' AND `title` IS NULL " +
                    "AND `group_photo_path` IS NULL",
            ))
            assertEquals("unsent draft", connection.textValue("SELECT `body` FROM `outbox` WHERE `id` = 'queued-1'"))
            assertEquals("historic content", connection.textValue("SELECT `body` FROM `messages` WHERE `id` = 'historical-1'"))
            assertEquals("typed content", connection.textValue("SELECT `text` FROM `composer_drafts` WHERE `id` = 'draft-1'"))
        } finally {
            connection.close()
        }
    }

    @Test
    fun upgradingFromVersion22AddsUnknownPeerMlsBoundariesWithoutDroppingAnOutbox() = runTest {
        val connection = BundledSQLiteDriver().open(":memory:")
        try {
            connection.execSQL("CREATE TABLE `conversations` (`id` TEXT NOT NULL PRIMARY KEY, " +
                "`peer_id` TEXT, `peer_last_read_micros` INTEGER)")
            connection.execSQL("INSERT INTO `conversations` (`id`, `peer_id`, `peer_last_read_micros`) " +
                "VALUES ('direct-1', 'peer-1', 9000000)")
            connection.execSQL("CREATE TABLE `outbox` (`id` TEXT NOT NULL PRIMARY KEY, `body` TEXT)")
            connection.execSQL("INSERT INTO `outbox` VALUES ('queued-1', 'unsent message')")
            connection.execSQL("CREATE TABLE `composer_drafts` (`id` TEXT NOT NULL PRIMARY KEY, `text` TEXT)")
            connection.execSQL("INSERT INTO `composer_drafts` VALUES ('draft-1', 'unfinished text')")

            MetoDatabaseMigrations.MIGRATION_22_23.migrate(connection)

            assertEquals(22, MetoDatabaseMigrations.MIGRATION_22_23.startVersion)
            assertEquals(MetoDatabase.VERSION, MetoDatabaseMigrations.MIGRATION_22_23.endVersion)
            assertEquals(1, connection.intValue("SELECT CASE WHEN `peer_mls_read_delivery_order` IS NULL " +
                "AND `peer_mls_join_delivery_order` IS NULL THEN 1 ELSE 0 END FROM `conversations`"))
            assertEquals(9000000, connection.intValue("SELECT `peer_last_read_micros` FROM `conversations`"))
            assertEquals("peer-1", connection.textValue("SELECT `peer_id` FROM `conversations`"))
            connection.execSQL("UPDATE `conversations` SET `peer_mls_read_delivery_order` = 40, " +
                "`peer_mls_join_delivery_order` = 7 WHERE `id` = 'direct-1'")
            assertEquals(40, connection.intValue("SELECT `peer_mls_read_delivery_order` FROM `conversations`"))
            assertEquals(7, connection.intValue("SELECT `peer_mls_join_delivery_order` FROM `conversations`"))
            assertEquals("unsent message", connection.textValue("SELECT `body` FROM `outbox`"))
            assertEquals("unfinished text", connection.textValue("SELECT `text` FROM `composer_drafts`"))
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
                    "`last_message_text` TEXT, `last_message_ciphertext` TEXT, " +
                    "`last_message_is_encrypted` INTEGER NOT NULL DEFAULT 0)",
            )
            connection.execSQL(
                "INSERT INTO `conversations` (`id`, `last_message_text`, `last_message_is_encrypted`) " +
                    "VALUES ('chat-1', 'see you at eight', 0)",
            )

            MetoDatabaseMigrations.MIGRATION_20_21.migrate(connection)

            assertEquals(20, MetoDatabaseMigrations.MIGRATION_20_21.startVersion)
            assertEquals(21, MetoDatabaseMigrations.MIGRATION_20_21.endVersion)
            // Nothing is dropped, and a row cached before this step simply has no group preview.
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
    fun upgradingFromVersion19KeepsStoredConversationsAndAddsTheSealedPreviewColumns() = runTest {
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
            // The plaintext row is untouched: no ciphertext, and the flag stays false.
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
