@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Schema migrations of [MetoDatabase], one per version step.
 *
 * Cached server data may simply be dropped (it is downloaded again), but the `outbox` holds
 * messages that exist nowhere else and must always survive. The resulting tables must match the
 * entities exactly (column names, types, nullability, defaults, indices): Room verifies them on open.
 */
internal object MetoDatabaseMigrations {

    /**
     * 1 → 2, message actions: replies, edits and reactions are stored with each message. Cached
     * messages lack them, so they are dropped together with their paging state and downloaded again.
     */
    val MIGRATION_1_2: Migration = Migration(1, 2) { connection ->
        connection.execAll(
            "ALTER TABLE `messages` ADD COLUMN `reply_json` TEXT",
            "ALTER TABLE `messages` ADD COLUMN `edited_at_micros` INTEGER",
            "ALTER TABLE `messages` ADD COLUMN `reactions_json` TEXT",
            "DELETE FROM `messages`",
            "DELETE FROM `paging_state` WHERE `list_key` LIKE 'messages:%'",
        )
    }

    /**
     * 2 → 3, personal stars: each stored message carries whether the user starred it. Cached
     * messages lack the flag, so they are dropped together with their paging state and
     * downloaded again with it.
     */
    val MIGRATION_2_3: Migration = Migration(2, 3) { connection ->
        connection.execAll(
            "ALTER TABLE `messages` ADD COLUMN `is_starred` INTEGER NOT NULL DEFAULT 0",
            "DELETE FROM `messages`",
            "DELETE FROM `paging_state` WHERE `list_key` LIKE 'messages:%'",
        )
    }

    /** 3 → 4, the local sticker library. Existing cached messages and outbox entries are untouched. */
    val MIGRATION_3_4: Migration = Migration(3, 4) { connection ->
        connection.execAll(
            """
            CREATE TABLE IF NOT EXISTS `sticker_packs` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `created_at_millis` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
            """
            CREATE TABLE IF NOT EXISTS `sticker_pack_items` (
                `id` TEXT NOT NULL,
                `pack_id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `uri` TEXT NOT NULL,
                `mime_type` TEXT NOT NULL,
                `size_bytes` INTEGER NOT NULL,
                `position` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`pack_id`) REFERENCES `sticker_packs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent(),
            "CREATE INDEX IF NOT EXISTS `index_sticker_pack_items_pack_id` ON `sticker_pack_items` (`pack_id`)",
        )
    }

    /** 4 → 5, sticker-library backup metadata and durable deletion tombstones. */
    val MIGRATION_4_5: Migration = Migration(4, 5) { connection ->
        connection.execAll(
            "ALTER TABLE `sticker_packs` ADD COLUMN `updated_at_millis` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `sticker_packs` ADD COLUMN `is_deleted` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `sticker_pack_items` ADD COLUMN `updated_at_millis` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE `sticker_pack_items` ADD COLUMN `is_deleted` INTEGER NOT NULL DEFAULT 0",
            "UPDATE `sticker_packs` SET `updated_at_millis` = `created_at_millis`",
            """
            UPDATE `sticker_pack_items`
            SET `updated_at_millis` = COALESCE(
                (SELECT `created_at_millis` FROM `sticker_packs` WHERE `sticker_packs`.`id` = `sticker_pack_items`.`pack_id`),
                0
            )
            """.trimIndent(),
        )
    }

    /** 5 → 6, cache direct and group conversations in one table; the outbox is untouched. */
    val MIGRATION_5_6: Migration = Migration(5, 6) { connection ->
        connection.execAll(
            "DROP INDEX IF EXISTS `index_conversations_last_activity_micros_id`",
            "ALTER TABLE `conversations` RENAME TO `conversations_v5`",
            """
            CREATE TABLE `conversations` (
                `id` TEXT NOT NULL,
                `last_activity_micros` INTEGER NOT NULL,
                `peer_id` TEXT,
                `peer_username` TEXT,
                `peer_display_name` TEXT,
                `peer_avatar_url` TEXT,
                `peer_last_read_micros` INTEGER,
                `unread_count` INTEGER NOT NULL,
                `last_message_id` TEXT,
                `last_message_sender_id` TEXT,
                `last_message_kind` TEXT,
                `last_message_text` TEXT,
                `last_message_sent_micros` INTEGER,
                `last_message_attachment_count` INTEGER NOT NULL,
                `last_message_file_name` TEXT,
                `last_message_duration_ms` INTEGER,
                `kind` TEXT NOT NULL DEFAULT 'direct',
                `title` TEXT,
                `current_user_role` TEXT,
                `participants_json` TEXT,
                PRIMARY KEY(`id`)
            )
            """.trimIndent(),
            """
            INSERT INTO `conversations` (
                `id`, `last_activity_micros`, `peer_id`, `peer_username`, `peer_display_name`,
                `peer_avatar_url`, `peer_last_read_micros`, `unread_count`, `last_message_id`,
                `last_message_sender_id`, `last_message_kind`, `last_message_text`,
                `last_message_sent_micros`, `last_message_attachment_count`, `last_message_file_name`,
                `last_message_duration_ms`
            )
            SELECT
                `id`, `last_activity_micros`, `peer_id`, `peer_username`, `peer_display_name`,
                `peer_avatar_url`, `peer_last_read_micros`, `unread_count`, `last_message_id`,
                `last_message_sender_id`, `last_message_kind`, `last_message_text`,
                `last_message_sent_micros`, `last_message_attachment_count`, `last_message_file_name`,
                `last_message_duration_ms`
            FROM `conversations_v5`
            """.trimIndent(),
            "CREATE INDEX `index_conversations_last_activity_micros_id` ON `conversations` (`last_activity_micros`, `id`)",
            "DROP TABLE `conversations_v5`",
        )
    }

    /** 6 → 7, store the private Storage path of each group's photo. */
    val MIGRATION_6_7: Migration = Migration(6, 7) { connection ->
        connection.execSQL("ALTER TABLE `conversations` ADD COLUMN `group_photo_path` TEXT")
    }

    /** 7 → 8, the mute state of each conversation (notifications, ADR 0013). */
    val MIGRATION_7_8: Migration = Migration(7, 8) { connection ->
        connection.execSQL("ALTER TABLE `conversations` ADD COLUMN `muted_until_micros` INTEGER")
    }

    /**
     * 8 → 9, the record of the message files this device downloaded and kept: media plays offline
     * and a storage list can account for what the app holds. A new table, so nothing cached is
     * touched; the files themselves were never recorded before and are downloaded again on demand.
     */
    val MIGRATION_8_9: Migration = Migration(8, 9) { connection ->
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `media_files` (
                `path` TEXT NOT NULL,
                `local_path` TEXT NOT NULL,
                `file_name` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `mime_type` TEXT,
                `size_bytes` INTEGER NOT NULL,
                `downloaded_at_micros` INTEGER NOT NULL,
                `saved_to_device` INTEGER NOT NULL,
                PRIMARY KEY(`path`)
            )
            """.trimIndent(),
        )
    }

    /**
     * 9 → 10, profile editing: the signed-in user's stored profile gains the first name, last name
     * and bio the profile screen edits. The row is kept (the columns are nullable) and the next
     * refresh fills them in from the server.
     */
    val MIGRATION_9_10: Migration = Migration(9, 10) { connection ->
        connection.execAll(
            "ALTER TABLE `profiles` ADD COLUMN `first_name` TEXT",
            "ALTER TABLE `profiles` ADD COLUMN `last_name` TEXT",
            "ALTER TABLE `profiles` ADD COLUMN `bio` TEXT",
        )
    }

    /**
     * 10 → 11, the picker's recent stickers: a new device-local table of the stickers sent lately
     * (user-authored data next to the sticker library, so it ships a migration like it, R-OFF-7).
     */
    val MIGRATION_10_11: Migration = Migration(10, 11) { connection ->
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `sticker_recent_uses` (
                `key` TEXT NOT NULL,
                `pack_id` TEXT,
                `sticker_id` TEXT,
                `bundled_id` TEXT,
                `used_at_millis` INTEGER NOT NULL,
                PRIMARY KEY(`key`)
            )
            """.trimIndent(),
        )
    }

    /**
     * 11 → 12, the pinned chats: each stored conversation carries when the signed-in user pinned it
     * (ADR 0032). The chat list order reads it, so the column is added to the cache in place and
     * nothing is dropped — the outbox must survive every schema change.
     */
    val MIGRATION_11_12: Migration = Migration(11, 12) { connection ->
        connection.execSQL("ALTER TABLE `conversations` ADD COLUMN `pinned_at_micros` INTEGER")
    }

    /**
     * 12 → 13, the archived chats: each stored conversation carries when the signed-in user
     * archived it (ADR 0033). The chats list and the Archive share one table and are told apart by
     * this column, so it is added in place and nothing is dropped — the outbox must survive every
     * schema change.
     */
    val MIGRATION_12_13: Migration = Migration(12, 13) { connection ->
        connection.execSQL("ALTER TABLE `conversations` ADD COLUMN `archived_at_micros` INTEGER")
    }

    /**
     * 13 → 14, the composer drafts: the unsent text of each conversation, with the reply it quotes,
     * so leaving a chat does not throw it away (ADR 0034). A draft is typed by the user and exists
     * nowhere else, so it is created as a table of its own; nothing stored before is dropped — the
     * outbox must survive every schema change.
     */
    val MIGRATION_13_14: Migration = Migration(13, 14) { connection ->
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `composer_drafts` (
                `conversation_id` TEXT NOT NULL,
                `text` TEXT NOT NULL,
                `reply_json` TEXT,
                `updated_at_micros` INTEGER NOT NULL,
                PRIMARY KEY(`conversation_id`)
            )
            """.trimIndent(),
        )
    }

    /**
     * 14 → 15, group mentions: each stored message carries the members it calls by name (ADR 0040).
     * The list lives beside the content instead of inside it, so a message written by this version
     * still reads as ordinary text on an older one (its content JSON is unchanged). Nothing is
     * dropped — the outbox must survive every schema change.
     */
    val MIGRATION_14_15: Migration = Migration(14, 15) { connection ->
        connection.execSQL("ALTER TABLE `messages` ADD COLUMN `mentions_json` TEXT")
    }

    /**
     * 15 → 16, the in-app half of a mention (ADR 0040): the chat-list row keeps whether its newest
     * message calls the signed-in user by name, the one fact the in-app banner needs to apply the
     * rule `send-push` already applies. Not drawn in the list; `0` for every stored row, which is
     * what a conversation without a fetched mention means.
     */
    val MIGRATION_15_16: Migration = Migration(15, 16) { connection ->
        connection.execSQL(
            "ALTER TABLE `conversations` ADD COLUMN `last_message_mentions_me` INTEGER NOT NULL DEFAULT 0",
        )
    }

    /**
     * 16 → 17, the visible backup (ADR 0041): every sticker-library row records whether the
     * account's private backup has accepted it yet. Existing rows start as pending — this device
     * cannot prove the cloud copy matches until it performs its first reconcile — and are cleared
     * by that reconcile. Nothing is dropped: the library is user-authored data (R-OFF-7).
     */
    val MIGRATION_16_17: Migration = Migration(16, 17) { connection ->
        connection.execAll(
            "ALTER TABLE `sticker_packs` ADD COLUMN `backup_pending` INTEGER NOT NULL DEFAULT 1",
            "ALTER TABLE `sticker_pack_items` ADD COLUMN `backup_pending` INTEGER NOT NULL DEFAULT 1",
        )
    }

    /**
     * 17 → 18, server-side link previews (ADR 0045): cached messages store their verified
     * Open Graph preview beside the content (`link_preview_json`) so previews render immediately
     * offline while the outbox, drafts and sticker library stay untouched in place.
     */
    val MIGRATION_17_18: Migration = Migration(17, 18) { connection ->
        connection.execSQL("ALTER TABLE `messages` ADD COLUMN `link_preview_json` TEXT")
    }

    /**
     * 18 → 19, E2EE messaging (ADR 0048): cached messages can carry ciphertext + nonce + the
     * sender key id instead of a plaintext body. The columns are nullable, so stored legacy rows
     * (and the outbox) stay in place and keep rendering as plaintext.
     */
    val MIGRATION_18_19: Migration = Migration(18, 19) { connection ->
        connection.execAll(
            "ALTER TABLE `messages` ADD COLUMN `ciphertext` TEXT",
            "ALTER TABLE `messages` ADD COLUMN `nonce` TEXT",
            "ALTER TABLE `messages` ADD COLUMN `sender_key_id` TEXT",
            "ALTER TABLE `messages` ADD COLUMN `is_encrypted` INTEGER NOT NULL DEFAULT 0",
        )
    }

    /**
     * 19 → 20, the sealed chat-list preview (ADR 0048 §2.10): the cached conversation keeps the
     * ciphertext of its newest message — never a plaintext preview — so the list can open it with
     * the device key and show what was said. Plaintext rows keep their `last_message_text` and the
     * new columns stay `null`/`0` for them.
     */
    val MIGRATION_19_20: Migration = Migration(19, 20) { connection ->
        connection.execAll(
            "ALTER TABLE `conversations` ADD COLUMN `last_message_ciphertext` TEXT",
            "ALTER TABLE `conversations` ADD COLUMN `last_message_nonce` TEXT",
            "ALTER TABLE `conversations` ADD COLUMN `last_message_sender_key_id` TEXT",
            "ALTER TABLE `conversations` ADD COLUMN `last_message_is_encrypted` INTEGER NOT NULL DEFAULT 0",
        )
    }

    /**
     * 20 -> 21, group previews (ADR 0057): the cached chat-list row also remembers the message a
     * sealed preview was bound to, its group signature and its membership epoch. Nothing is
     * dropped: a conversation cached before this step simply has no group preview until the next
     * refresh, and every other column keeps its meaning.
     */
    val MIGRATION_20_21: Migration = Migration(20, 21) { connection ->
        connection.execAll(
            "ALTER TABLE `conversations` ADD COLUMN `last_message_client_id` TEXT",
            "ALTER TABLE `conversations` ADD COLUMN `last_message_signature` TEXT",
            "ALTER TABLE `conversations` ADD COLUMN `last_message_group_epoch` INTEGER",
        )
    }

    /**
     * 21 → 22, encrypted OpenMLS provider rows. Values are envelope bytes only; old databases have
     * no MLS state to migrate, so the new table starts empty and does not rewrite existing rows.
     */
    val MIGRATION_21_22: Migration = Migration(21, 22) { connection ->
        connection.execAll(
            "CREATE TABLE IF NOT EXISTS `mls_storage_records` (" +
                "`owner_id` TEXT NOT NULL, `label` TEXT NOT NULL, `record_key` TEXT NOT NULL, " +
                "`item_index` INTEGER NOT NULL, `schema_generation` INTEGER NOT NULL, " +
                "`ciphertext` BLOB NOT NULL, " +
                "PRIMARY KEY(`owner_id`, `label`, `record_key`, `item_index`))",
            "CREATE INDEX IF NOT EXISTS `index_mls_storage_records_owner_id_label_record_key` " +
                "ON `mls_storage_records` (`owner_id`, `label`, `record_key`)",
        )
    }

    /** 22 → 23, the atomic incoming MLS event and dedupe rows. */
    val MIGRATION_22_23: Migration = Migration(22, 23) { connection ->
        connection.execAll(
            "CREATE TABLE IF NOT EXISTS `mls_incoming_events` (" +
                "`owner_id` TEXT NOT NULL, `group_id` BLOB NOT NULL, `canonical_id` TEXT NOT NULL, " +
                "`conversation_id` TEXT NOT NULL, `event_kind` TEXT NOT NULL, `epoch` INTEGER NOT NULL, " +
                "`ciphertext` BLOB NOT NULL, `authenticated_data` BLOB NOT NULL, " +
                "PRIMARY KEY(`owner_id`, `group_id`, `canonical_id`))",
            "CREATE INDEX IF NOT EXISTS `index_mls_incoming_events_owner_id_conversation_id` " +
                "ON `mls_incoming_events` (`owner_id`, `conversation_id`)",
            "CREATE INDEX IF NOT EXISTS `index_mls_incoming_events_owner_id_canonical_id` " +
                "ON `mls_incoming_events` (`owner_id`, `canonical_id`)",
            "CREATE TABLE IF NOT EXISTS `mls_dedupe_markers` (" +
                "`owner_id` TEXT NOT NULL, `group_id` BLOB NOT NULL, `canonical_id` TEXT NOT NULL, " +
                "`content_digest` BLOB NOT NULL, " +
                "PRIMARY KEY(`owner_id`, `group_id`, `canonical_id`))",
            "CREATE INDEX IF NOT EXISTS `index_mls_dedupe_markers_owner_id_canonical_id` " +
                "ON `mls_dedupe_markers` (`owner_id`, `canonical_id`)",
        )
    }

    /**
     * 23 → 24, the durable receive journal for the provider/app crash boundary.
     *
     * The journal is deliberately in the same Room database as the application effects. It records
     * an encrypted receive intent before an MLS provider mutation and is removed only after the
     * canonical event and dedupe marker are durable. A recovery pass can therefore distinguish a
     * committed operation from an interrupted one without storing plaintext or a second state copy.
     */
    val MIGRATION_23_24: Migration = Migration(23, 24) { connection ->
        connection.execAll(
            "CREATE TABLE IF NOT EXISTS `mls_commit_journal` (" +
                "`owner_id` TEXT NOT NULL, `local_device_id` TEXT NOT NULL, `group_id` BLOB NOT NULL, " +
                "`canonical_id` TEXT NOT NULL, `conversation_id` TEXT NOT NULL, `event_kind` TEXT NOT NULL, " +
                "`epoch` INTEGER NOT NULL, `ciphertext` BLOB NOT NULL, `authenticated_data` BLOB NOT NULL, " +
                "`content_digest` BLOB NOT NULL, `pre_state_digest` BLOB NOT NULL, " +
                "`post_state_digest` BLOB NOT NULL, `phase` TEXT NOT NULL, `created_at_millis` INTEGER NOT NULL, " +
                "`updated_at_millis` INTEGER NOT NULL, " +
                "PRIMARY KEY(`owner_id`, `local_device_id`, `group_id`, `canonical_id`))",
            "CREATE INDEX IF NOT EXISTS `index_mls_commit_journal_owner_id_phase` " +
                "ON `mls_commit_journal` (`owner_id`, `phase`)",
            "CREATE INDEX IF NOT EXISTS `index_mls_commit_journal_owner_id_local_device_id_created_at_millis` " +
                "ON `mls_commit_journal` (`owner_id`, `local_device_id`, `created_at_millis`)",
        )
    }

    /**
     * 24 → 25, removes the encrypted-message storage added by versions 19–24: the MLS provider
     * tables go away and the ciphertext columns on `messages` and `conversations` are dropped.
     * Cached messages and conversation previews are re-downloaded in plaintext on the next
     * refresh; the outbox, drafts and sticker library are untouched.
     */
    val MIGRATION_24_25: Migration = Migration(24, 25) { connection ->
        connection.execAll(
            "DROP TABLE IF EXISTS `mls_commit_journal`",
            "DROP TABLE IF EXISTS `mls_incoming_events`",
            "DROP TABLE IF EXISTS `mls_dedupe_markers`",
            "DROP TABLE IF EXISTS `mls_storage_records`",
            "ALTER TABLE `messages` DROP COLUMN `ciphertext`",
            "ALTER TABLE `messages` DROP COLUMN `nonce`",
            "ALTER TABLE `messages` DROP COLUMN `sender_key_id`",
            "ALTER TABLE `messages` DROP COLUMN `is_encrypted`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_ciphertext`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_nonce`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_sender_key_id`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_client_id`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_signature`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_group_epoch`",
            "ALTER TABLE `conversations` DROP COLUMN `last_message_is_encrypted`",
        )
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2,
        MIGRATION_2_3,
        MIGRATION_3_4,
        MIGRATION_4_5,
        MIGRATION_5_6,
        MIGRATION_6_7,
        MIGRATION_7_8,
        MIGRATION_8_9,
        MIGRATION_9_10,
        MIGRATION_10_11,
        MIGRATION_11_12,
        MIGRATION_12_13,
        MIGRATION_13_14,
        MIGRATION_14_15,
        MIGRATION_15_16,
        MIGRATION_16_17,
        MIGRATION_17_18,
        MIGRATION_18_19,
        MIGRATION_19_20,
        MIGRATION_20_21,
        MIGRATION_21_22,
        MIGRATION_22_23,
        MIGRATION_23_24,
        MIGRATION_24_25,
    )

    private fun SQLiteConnection.execAll(vararg statements: String) {
        for (statement in statements) execSQL(statement)
    }
}
