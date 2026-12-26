@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.local

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet

/**
 * Holds one [T] for the current database owner and replaces it when the owner changes, so state
 * kept in memory (e.g. how far a list was scrolled) never leaks into another account.
 */
internal class PerUser<T : Any>(private val create: (userId: String) -> T) {

    private val current = MutableStateFlow<Pair<String, T>?>(null)

    operator fun get(userId: String): T {
        current.value?.let { (owner, value) -> if (owner == userId) return value }
        val updated = current.updateAndGet { existing ->
            if (existing?.first == userId) existing else userId to create(userId)
        }
        return checkNotNull(updated).second
    }
}
