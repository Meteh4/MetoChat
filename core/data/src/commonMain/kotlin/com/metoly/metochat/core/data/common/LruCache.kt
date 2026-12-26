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

    // StateFlow conflates equal maps even if their iteration order changed. A fresh snapshot has
    // identity equality, so a read that only reorders keys still commits the LRU order atomically.
    private class Snapshot<K, V>(val values: LinkedHashMap<K, Hit<V>>)
    private val entries = MutableStateFlow(Snapshot(LinkedHashMap<K, Hit<V>>()))

    fun getOrMiss(key: K): Hit<V>? {
        var hit: Hit<V>? = null
        entries.update { current ->
            val found = current.values[key] ?: return@update current
            hit = found
            Snapshot(LinkedHashMap(current.values).apply {
                remove(key)
                this[key] = found
            })
        }
        return hit
    }

    fun clear() {
        entries.update { Snapshot(LinkedHashMap()) }
    }

    fun put(key: K, value: V) {
        entries.update { current ->
            Snapshot(LinkedHashMap(current.values).apply {
                remove(key)
                this[key] = Hit(value)
                while (size > maxSize) remove(keys.first())
            })
        }
    }
}
