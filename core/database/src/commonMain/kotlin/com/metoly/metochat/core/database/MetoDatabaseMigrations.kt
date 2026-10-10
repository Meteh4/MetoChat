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

    val ALL: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3)

    private fun SQLiteConnection.execAll(vararg statements: String) {
        for (statement in statements) execSQL(statement)
    }
}
