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

/** Ordered row keys with the transient typing row represented separately from the timeline list. */
internal class ArrivalKeyFrame(
    val rowKeys: List<String>,
    val owner: String,
    val hasTypingRow: Boolean,
    val typingKey: String,
) : AbstractList<String>() {
    override val size: Int get() = rowKeys.size + (if (hasTypingRow) 1 else 0)

    override fun get(index: Int): String {
        if (index !in 0 until size) throw IndexOutOfBoundsException("index=$index, size=$size")
        if (hasTypingRow && index == 0) return typingKey
        val offset = if (hasTypingRow) 1 else 0
        return rowKeys[index - offset]
    }

    fun hasSameRows(other: ArrivalKeyFrame): Boolean =
        owner == other.owner && rowKeys === other.rowKeys && typingKey == other.typingKey

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other is ArrivalKeyFrame && hasTypingRow == other.hasTypingRow && hasSameRows(other)) return true
        return super.equals(other)
    }
}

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
        val previousFrame = published as? ArrivalKeyFrame
        val nextFrame = keys as? ArrivalKeyFrame
        if (previousFrame != null && nextFrame != null &&
            previousFrame.hasSameRows(nextFrame) &&
            previousFrame.hasTypingRow != nextFrame.hasTypingRow &&
            repeatableKeys == this.repeatableKeys
        ) {
            // The timeline rows are unchanged; only the one transient typing key toggled. Update
            // its arrival directly instead of rebuilding or comparing N row keys (F11/F13).
            // `retired` deliberately keeps pointing at the last laid-out frame: that is the anchor
            // [retire] compares against to take its own typing-only fast path. Nulling it here made
            // every typing toggle fall through to the history-wide key rebuild — the O(N) pass this
            // pair of branches exists to avoid. The `published === retired` re-placement guard still
            // works, because the fast path only runs for a *new* frame instance.
            published = keys
            arriving.clear()
            if (nextFrame.hasTypingRow && previousCount > 0 &&
                (nextFrame.typingKey in repeatableKeys || nextFrame.typingKey !in recentlyVisibleKeys)
            ) {
                arriving.add(nextFrame.typingKey)
            }
            return
        }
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
        val currentFrame = published as? ArrivalKeyFrame
        val retiredFrame = retired as? ArrivalKeyFrame
        if (currentFrame != null && retiredFrame != null &&
            currentFrame.hasSameRows(retiredFrame) &&
            currentFrame.hasTypingRow != retiredFrame.hasTypingRow &&
            repeatableKeys == retiredRepeatableKeys
        ) {
            // Only the typing key changed since the last layout. Retire that one set entry without
            // replacing the history-wide previous/recently-visible key sets.
            retired = published
            retiredKeys = published
            if (currentFrame.hasTypingRow) {
                previousKeys.add(currentFrame.typingKey)
                if (currentFrame.typingKey !in repeatableKeys) rememberRecentlyVisible(currentFrame.typingKey)
            } else {
                previousKeys.remove(currentFrame.typingKey)
            }
            previousCount = published.size
            arriving.clear()
            return
        }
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
                rememberRecentlyVisible(key)
            }
        }
        // Every placement of a new frame retires its arrival flags, even when no key changed:
        // otherwise a row that merely scrolls into view later would replay its entrance.
        arriving.clear()
    }

    private fun rememberRecentlyVisible(key: String) {
        recentlyVisibleKeys.remove(key)
        recentlyVisibleKeys.add(key)
        while (recentlyVisibleKeys.size > MAX_REMEMBERED_ARRIVAL_KEYS) {
            val oldest = recentlyVisibleKeys.firstOrNull() ?: break
            recentlyVisibleKeys.remove(oldest)
        }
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

/** The shared count and divider position for one unread anchor. */
internal data class UnreadSummary(val messageCount: Int, val dividerIndex: Int)

private val noUnreadSummary = UnreadSummary(messageCount = 0, dividerIndex = -1)

/**
 * Finds both the badge count and divider position in one newest-first walk (F09/F10). The anchor
 * marks the first row the reader had already seen; every preceding message is new, while separators
 * and group events affect the divider's row index but not the count.
 *
 * A missing anchor has no reliable boundary, so both values are zero/hidden rather than treating all
 * loaded history as unread. When the reader is at the newest edge, the count remains zero but the
 * divider index is retained exactly as before; the list's visibility flag controls whether it shows.
 */
internal fun unreadSummary(
    items: List<ChatItemUi>,
    isScrolledUp: Boolean,
    anchorKey: String?,
): UnreadSummary {
    if (anchorKey == null) return noUnreadSummary
    var unseen = 0
    for (index in items.indices) {
        val item = items[index]
        if (item.key == anchorKey) {
            if (index == 0) return noUnreadSummary
            return UnreadSummary(messageCount = if (isScrolledUp) unseen else 0, dividerIndex = index)
        }
        if (isScrolledUp && item is MessageItemUi) unseen++
    }
    return noUnreadSummary
}

/** The jump button's badge count; retained as a pure helper for its focused unit tests. */
internal fun unseenMessageCount(items: List<ChatItemUi>, isScrolledUp: Boolean, anchorKey: String?): Int =
    if (isScrolledUp) unreadSummary(items, isScrolledUp = true, anchorKey = anchorKey).messageCount else 0
