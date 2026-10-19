@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.realtime

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One [Mutex] per key, created on demand and dropped when nobody holds or waits for it. */
internal class TopicLocks {

    private class Lock {
        val mutex = Mutex()
        var users: Int = 0
    }

    private val guard = Mutex()
    private val locks = HashMap<String, Lock>()

    /** Runs [block] while holding the lock of [key]; callers of the same key run one at a time. */
    suspend fun <T> withLock(key: String, block: suspend () -> T): T {
        val lock = guard.withLock { locks.getOrPut(key) { Lock() }.also { it.users++ } }
        try {
            return lock.mutex.withLock { block() }
        } finally {
            withContext(NonCancellable) {
                guard.withLock { if (--lock.users == 0) locks.remove(key) }
            }
        }
    }
}
