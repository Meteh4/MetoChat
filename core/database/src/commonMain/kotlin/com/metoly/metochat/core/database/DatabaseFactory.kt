@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.databasesDir
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

/** A Room builder for the database file at [path] (platform specific: Room's builders are). */
@Suppress("unused") // Used by platform actual implementations.
internal expect fun metoDatabaseBuilder(path: String): RoomDatabase.Builder<MetoDatabase>

/**
 * Opens the database in the platform's database directory, on the bundled SQLite (same SQLite
 * version and features on every platform).
 *
 * The database is mostly a cache, but the outbox holds messages that exist nowhere else, so every
 * schema change comes with a migration in [MetoDatabaseMigrations] (PROJECT_RULES §8.8). Only a
 * version without a migration path (e.g. a downgrade) still recreates the database.
 */
internal fun createMetoDatabase(): MetoDatabase =
    metoDatabaseBuilder((FileKit.databasesDir / MetoDatabase.FILE_NAME).path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(*MetoDatabaseMigrations.ALL)
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
