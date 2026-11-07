@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi

/**
 * The edge an arriving row comes from (R-MOT-9): its own side. A message the user sent is drawn at
 * the end and enters from the end — from the composer it just left; everything else enters from
 * the start, where the conversation itself is reading from.
 */
internal enum class ArrivalSide { Start, End }

/**
 * One frame of bookkeeping about rows that just arrived at the newest edge of the list: a live
 * message (sent or received) or the typing indicator popping in — as opposed to older history
 * pages loading at the tail, or the conversation first appearing on screen. Laid-out message keys
 * are remembered in a bounded cache, so a brief gap between an optimistic outbox row and its stored
 * row cannot replay the entrance; the typing key is explicitly repeatable. [retire] runs from the
 * list's `Modifier.onPlaced` — after measure, so the rows of the arrival frame have already read
 * their flags — and a row that merely scrolls into view later never plays an arrival animation.
 *
 * Deliberately not snapshot state: this is per-frame bookkeeping, not UI state, and publishing it
 * during composition must never schedule recomposition.
 */
internal class MessageArrivals {
    private val previousKeys = mutableSetOf<String>()
    private val recentlyVisibleKeys = linkedSetOf<String>()
    private var previousCount = 0
    private var published: List<String> = emptyList()
    /** The frame already recorded by [retire]; a second placement of it costs nothing (F11). */
    private var retired: List<String>? = null
    /** The key list and repeatable policy the two linked sets were last rebuilt from (F11). */
    private var retiredKeys: List<String> = emptyList()
    private var retiredRepeatableKeys: Set<String> = emptySet()
    private var repeatableKeys: Set<String> = emptySet()
    private val arriving = mutableSetOf<String>()

    /** Publishes this frame's arrivals from the ordered row keys (the newest edge first). */
    fun publish(keys: List<String>, repeatableKeys: Set<String> = emptySet()) {
        // The caller keeps one row list instance until the timeline actually changes. Republishing
        // that identical frame would rescan every key and re-arm the same arrivals on each
        // recomposition of the screen for no reason. A field change (reaction, upload %, read
        // receipt) still rebuilds a *new* list holding exactly the same row keys: comparing them
        // costs N string comparisons and allocates nothing, while the scan below would build a set
        // and walk the whole loaded history for a frame in which nothing arrived (F11). The
        // repeatable policy is part of the frame even when the keys are not.
        if ((keys === published || keys == published) && repeatableKeys == this.repeatableKeys) return
        published = keys
        retired = null
        this.repeatableKeys = repeatableKeys
        arriving.clear()
        // arrivingKeys already returns an insertion-ordered set; adding the eligible keys straight
        // into `arriving` avoids a second throw-away ArrayList on every new frame (F11).
        for (key in arrivingKeys(previousKeys, previousCount, keys)) {
            if (key in repeatableKeys || key !in recentlyVisibleKeys) arriving.add(key)
        }
    }

    /** Records the published frame and retires its arrivals; call after the list is laid out. */
    fun retire() {
        // onPlaced fires on every placement of the list (a keyboard or inset change can trigger
        // another one without any new rows). The first call for a frame already recorded all keys
        // and cleared the arrival flags; repeating those O(N) passes on the main thread would
        // scale with the whole loaded history for no change in behaviour (F11).
        if (published === retired) return
        retired = published
        // A reaction, edit, read cursor or upload tick rebuilds the timeline — and therefore a new
        // key list instance — without changing a single row key. `publish` cannot use a reference
        // guard there, and rewriting both N-entry linked sets would allocate roughly 2N nodes and
        // walk the whole loaded history for no new fact. An equality check costs N string
        // comparisons and allocates nothing; a real new row still takes the full path (F11).
        val keysChanged = published != retiredKeys || repeatableKeys != retiredRepeatableKeys
        if (keysChanged) {
            retiredKeys = published
            retiredRepeatableKeys = repeatableKeys
            previousKeys.clear()
            previousKeys.addAll(published)
            previousCount = published.size
            // A keyed message can briefly disappear between its optimistic outbox row and stored
            // row. Remember laid-out keys so that this handoff, or a refresh, cannot replay its
            // entrance. The typing row is intentionally repeatable each time it appears.
            for (index in published.lastIndex downTo 0) {
                val key = published[index]
                if (key in repeatableKeys) continue
                recentlyVisibleKeys.remove(key)
                recentlyVisibleKeys.add(key)
            }
            while (recentlyVisibleKeys.size > MAX_REMEMBERED_ARRIVAL_KEYS) {
                val oldest = recentlyVisibleKeys.firstOrNull() ?: break
                recentlyVisibleKeys.remove(oldest)
            }
        }
        // Every placement of a new frame retires its arrival flags, even when no key changed:
        // otherwise a row that merely scrolls into view later would replay its entrance.
        arriving.clear()
    }

    /** True only during a row's arrival frame; read once per row at its first composition. */
    fun isArriving(key: String): Boolean = key in arriving
}

private const val MAX_REMEMBERED_ARRIVAL_KEYS = 512

/**
 * The keys of rows that just arrived at the newest edge: **new** keys sitting before the older
 * rows that are still on screen. Keys appended after those are older history pages (or the
 * loading footer) and come in silently, and the very first population (`previousCount == 0`) is
 * the conversation opening, not a message arriving — it must not animate a screen full of rows.
 */
internal fun arrivingKeys(previousKeys: Set<String>, previousCount: Int, keys: List<String>): Set<String> {
    if (previousCount == 0 || keys.isEmpty()) return emptySet()
    // Surviving old rows end at their last key; everything past it is history arriving at the tail.
    // Walking backwards finds that boundary after the few tail rows instead of scanning the whole
    // list a first time. The second pass then visits only the rows that could actually arrive, so
    // the arriving prefix plus the tail replaces two full O(N) sweeps, with no lambdas (F11).
    var lastSurvivor = -1
    for (index in keys.lastIndex downTo 0) {
        if (keys[index] in previousKeys) {
            lastSurvivor = index
            break
        }
    }
    // With no survivor beyond index 0 there is no older row to anchor the boundary: nothing here
    // can be a new edge arrival (a full refresh or a list reset is not an arrival).
    if (lastSurvivor <= 0) return emptySet()
    val arrivals = mutableSetOf<String>()
    for (index in 0 until lastSurvivor) {
        val key = keys[index]
        if (key !in previousKeys) arrivals.add(key)
    }
    return arrivals
}

/**
 * How many messages sit above the reader while the list is scrolled away from the newest edge —
 * the number the jump-to-latest button wears, so the button can say how much was missed instead of
 * only that something was.
 *
 * [anchorKey] is the newest row the reader last had at the bottom. Everything before it in
 * [items] (the list is newest-first) is newer than what they saw. Separators, membership events
 * and the typing row are not messages; a message sent from this account on another device is.
 *
 * Zero when the reader is at the newest edge, when nothing has arrived yet, and when the anchor
 * itself is gone — a row that no longer exists cannot mark a boundary, and counting the whole list
 * instead would report history as unread.
 */
internal fun unseenMessageCount(items: List<ChatItemUi>, isScrolledUp: Boolean, anchorKey: String?): Int {
    if (!isScrolledUp || anchorKey == null) return 0
    // One walk, no indexOfFirst/subList lambdas and no subList view. The anchor usually sits only
    // a handful of rows from the newest edge, so this stops long before the loaded history ends;
    // a missing anchor still returns 0 instead of reporting the whole list (F09/F10).
    var unseen = 0
    for (index in items.indices) {
        val item = items[index]
        if (item.key == anchorKey) return if (index > 0) unseen else 0
        if (item is MessageItemUi) unseen++
    }
    return 0
}
