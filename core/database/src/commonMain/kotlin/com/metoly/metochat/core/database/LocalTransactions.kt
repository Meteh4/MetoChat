@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction

/**
 * Runs several database writes atomically. An interface so that code using it can be tested
 * without a database.
 */
public interface LocalTransactions {

    /** Runs [block] in one write transaction; DAO calls made inside it join the transaction. */
    public suspend fun <R> write(block: suspend () -> R): R

    /**
     * Requests a checkpoint after a protected-record deletion or replacement.
     *
     * The default is intentionally a no-op for in-memory/test implementations. The Room
     * implementation runs a writer-side WAL truncate checkpoint after the delete transaction has
     * committed; this is a hygiene boundary, not a promise that operating-system snapshots or
     * backups have been erased.
     */
    public suspend fun checkpointAfterProtectedDelete() {}
}

/** Erases every table, e.g. on sign-out. */
public fun interface LocalDataEraser {
    public suspend fun eraseAll()
}

internal class RoomLocalTransactions(private val database: MetoDatabase) : LocalTransactions {
    override suspend fun <R> write(block: suspend () -> R): R = database.withWriteTransaction { block() }

    override suspend fun checkpointAfterProtectedDelete() {
        // This runs after the delete transaction has committed and on Room's single writer
        // connection. SQLite reports a busy checkpoint as a result row rather than throwing; the
        // next protected deletion retries the same hygiene operation.
        database.useWriterConnection { it.executeSQL("PRAGMA wal_checkpoint(TRUNCATE)") }
    }
}

internal class RoomLocalDataEraser(private val database: MetoDatabase) : LocalDataEraser {
    override suspend fun eraseAll() {
        database.clearAllTables()
    }
}
