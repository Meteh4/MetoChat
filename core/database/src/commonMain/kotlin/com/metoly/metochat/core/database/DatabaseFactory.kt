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
 * schema change comes with a migration in [MetoDatabaseMigrations] (PROJECT_RULES §8.8).
 *
 * **No destructive fallback, in either direction** (P01-036). A missing migration fails loudly in development and in a migration test, and a **downgrade** — a
 * database written by a newer build — now fails the same way instead of recreating the file. The rows a downgrade would have deleted are the ones a user cannot get
 * back: a queued message, a sticker whose only copy is the local file (ADR 0012), and, since P01-015/P01-016, drafts and outbox payloads that exist nowhere else.
 *
 * What a downgrade sees today is an exception on the first query — visible, and not silent data loss, but not yet a screen. **P01-037** turns it into a typed
 * `LocalDatabaseState.Incompatible` that the app can show and offer recovery from; until that lands, this file deliberately prefers a crash to a wipe.
 */
internal fun createMetoDatabase(): MetoDatabase =
    metoDatabaseBuilder((FileKit.databasesDir / MetoDatabase.FILE_NAME).path)
        .setDriver(BundledSQLiteDriver())
        .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
        // Room callbacks configure the opened connection. Keep one connection until a dedicated
        // per-connection driver hook exists, so secure_delete cannot silently be absent on a writer.
        .setSingleConnectionPool()
        .setQueryCoroutineContext(Dispatchers.IO)
        .addMigrations(*MetoDatabaseMigrations.ALL)
        .addCallback(MlsStorageSqliteSecurityCallback)
        .build()
