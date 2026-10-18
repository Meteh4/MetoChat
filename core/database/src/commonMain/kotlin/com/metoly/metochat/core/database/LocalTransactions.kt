@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.database

import androidx.room3.withWriteTransaction

/**
 * Runs several database writes atomically. An interface so that code using it can be tested
 * without a database.
 */
public interface LocalTransactions {

    /** Runs [block] in one write transaction; DAO calls made inside it join the transaction. */
    public suspend fun <R> write(block: suspend () -> R): R
}

/** Erases every table, e.g. on sign-out. */
public fun interface LocalDataEraser {
    public suspend fun eraseAll()
}

internal class RoomLocalTransactions(private val database: MetoDatabase) : LocalTransactions {
    override suspend fun <R> write(block: suspend () -> R): R = database.withWriteTransaction { block() }
}

internal class RoomLocalDataEraser(private val database: MetoDatabase) : LocalDataEraser {
    override suspend fun eraseAll() {
        database.clearAllTables()
    }
}
