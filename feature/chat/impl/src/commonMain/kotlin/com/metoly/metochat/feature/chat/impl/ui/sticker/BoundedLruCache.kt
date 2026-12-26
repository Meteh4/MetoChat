@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

/**
 * A small weighted least-recently-used cache. The value weights and entry count are both bounded,
 * so a single large image cannot evict the whole budget repeatedly or grow it without limit.
 *
 * Callers use this cache from the UI dispatcher; it deliberately has no synchronization overhead.
 */
internal class BoundedLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val maxWeight: Long,
    private val weightOf: (V) -> Long,
) {
    private val entries = LinkedHashMap<K, V>()
    private var currentWeight = 0L

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxWeight > 0L) { "maxWeight must be positive" }
    }

    /** Returns [key] and makes it the most recently used entry. */
    fun get(key: K): V? {
        val value = entries.remove(key) ?: return null
        entries[key] = value
        return value
    }

    /** Adds [value], evicting the oldest entries until both bounds are met. */
    fun put(key: K, value: V) {
        val weight = weightOf(value).coerceAtLeast(0L)
        remove(key)
        if (weight > maxWeight) return

        while (entries.isNotEmpty() && (entries.size >= maxEntries || currentWeight > maxWeight - weight)) {
            evictOldest()
        }
        entries[key] = value
        currentWeight += weight
    }

    /** Releases every cached value. */
    fun clear() {
        entries.clear()
        currentWeight = 0L
    }

    private fun remove(key: K) {
        entries.remove(key)?.let { value -> currentWeight -= weightOf(value).coerceAtLeast(0L) }
    }

    private fun evictOldest() {
        val oldestKey = entries.keys.firstOrNull() ?: return
        remove(oldestKey)
    }
}
