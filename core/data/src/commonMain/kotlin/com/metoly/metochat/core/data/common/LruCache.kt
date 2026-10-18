@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.common

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * A small thread-safe least-recently-used cache. Values may be `null`, so a lookup returns a
 * [Hit] (or `null` for a miss).
 */
internal class LruCache<K : Any, V>(private val maxSize: Int) {

    class Hit<V>(val value: V)

    // LinkedHashMap keeps insertion order; re-inserting on access makes it recency order.
    private val entries = MutableStateFlow<LinkedHashMap<K, Hit<V>>>(LinkedHashMap())

    fun getOrMiss(key: K): Hit<V>? {
        var hit: Hit<V>? = null
        entries.update { current ->
            val found = current[key] ?: return@update current
            hit = found
            LinkedHashMap(current).apply {
                remove(key)
                this[key] = found
            }
        }
        return hit
    }

    fun clear() {
        entries.value = LinkedHashMap()
    }

    fun put(key: K, value: V) {
        entries.update { current ->
            LinkedHashMap(current).apply {
                remove(key)
                this[key] = Hit(value)
                while (size > maxSize) remove(keys.first())
            }
        }
    }
}
