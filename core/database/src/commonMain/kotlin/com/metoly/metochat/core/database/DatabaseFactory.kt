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
internal expect fun metoDatabaseBuilder(path: String): RoomDatabase.Builder<MetoDatabase>

/**
 * Opens the database in the platform's database directory, on the bundled SQLite (same SQLite
 * version and features on every platform).
 *
 * The database is a cache: a schema change without a migration recreates it, and everything is
 * downloaded again. The outbox is the only data that cannot be downloaded again, so schema
 * changes touching it MUST come with a migration (PROJECT_RULES §8.8).
 */
internal fun createMetoDatabase(): MetoDatabase =
    metoDatabaseBuilder((FileKit.databasesDir / MetoDatabase.FILE_NAME).path)
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .fallbackToDestructiveMigration(dropAllTables = true)
        .build()
