@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

/**
 * The edge an arriving row comes from (R-MOT-9): its own side. A message the user sent is drawn at
 * the end and enters from the end — from the composer it just left; everything else enters from
 * the start, where the conversation itself is reading from.
 */
internal enum class ArrivalSide { Start, End }

/**
 * One frame of bookkeeping about rows that just arrived at the newest edge of the list: a live
 * message (sent or received) or the typing indicator popping in — as opposed to older history
 * pages loading at the tail, or the conversation first appearing on screen. Rows read
 * [isArriving] exactly once, when they first compose, and [retire] runs from the list's
 * `Modifier.onPlaced` — after measure, so the rows of the arrival frame have already read their
 * flags — so a row that merely scrolls into view later never plays an arrival animation.
 *
 * Deliberately not snapshot state: this is per-frame bookkeeping, not UI state, and publishing it
 * during composition must never schedule recomposition.
 */
internal class MessageArrivals {
    private val previousKeys = mutableSetOf<String>()
    private var previousCount = 0
    private var published: List<String> = emptyList()
    private val arriving = mutableSetOf<String>()

    /** Publishes this frame's arrivals from the ordered row keys (the newest edge first). */
    fun publish(keys: List<String>) {
        published = keys
        arriving.clear()
        arriving.addAll(arrivingKeys(previousKeys, previousCount, keys))
    }

    /** Records the published frame and retires its arrivals; call after the list is laid out. */
    fun retire() {
        previousKeys.clear()
        previousKeys.addAll(published)
        previousCount = published.size
        arriving.clear()
    }

    /** True only during a row's arrival frame; read once per row at its first composition. */
    fun isArriving(key: String): Boolean = key in arriving
}

/**
 * The keys of rows that just arrived at the newest edge: **new** keys sitting before the older
 * rows that are still on screen. Keys appended after those are older history pages (or the
 * loading footer) and come in silently, and the very first population (`previousCount == 0`) is
 * the conversation opening, not a message arriving — it must not animate a screen full of rows.
 */
internal fun arrivingKeys(previousKeys: Set<String>, previousCount: Int, keys: List<String>): Set<String> {
    if (previousCount == 0) return emptySet()
    // Surviving old rows end at their last key; everything past it is history arriving at the tail.
    var lastSurvivor = -1
    keys.forEachIndexed { index, key -> if (key in previousKeys) lastSurvivor = index }
    return keys.filterIndexedTo(mutableSetOf()) { index, key -> index < lastSurvivor && key !in previousKeys }
}
