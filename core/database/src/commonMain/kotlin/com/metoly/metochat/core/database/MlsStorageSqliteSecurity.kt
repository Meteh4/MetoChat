@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.RoomDatabase
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.async.executeSQL

/**
 * Per-connection SQLite settings for protected MLS rows.
 *
 * `secure_delete` asks SQLite to overwrite deleted cell content instead of merely putting the
 * space on its free-list. It is a database hygiene control, not a cryptographic erasure proof:
 * WAL frames, backups, filesystem snapshots, and already-copied pages remain subject to their own
 * lifecycle. The owner-key destruction path is still the final cryptographic erasure boundary.
 *
 * This callback deliberately performs no `VACUUM`, table recreation, or destructive fallback. A
 * failure to configure the connection is allowed to fail database opening rather than silently
 * downgrade MLS deletion to an unprotected mode.
 */
internal object MlsStorageSqliteSecurityCallback : RoomDatabase.Callback() {

    override suspend fun onOpen(connection: SQLiteConnection) {
        connection.executeSQL("PRAGMA secure_delete = ON")
        // Keep the WAL policy explicit. A checkpoint remains a separate lifecycle operation and
        // must not be hidden inside a record delete while another Room reader may be active.
        connection.executeSQL("PRAGMA wal_autocheckpoint = 1000")
    }
}
