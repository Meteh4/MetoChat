@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.paging

import com.metoly.metochat.core.database.entity.ConversationKeyRow
import com.metoly.metochat.core.database.entity.NameKeyRow
import com.metoly.metochat.core.database.entity.TimeKeyRow
import kotlinx.serialization.Serializable

/**
 * Position of an item in a list ordered newest first: time (microseconds), then id, both
 * descending — exactly the order of the server's keyset queries (PROJECT_RULES §8.4).
 */
@Serializable
internal data class TimeKey(val micros: Long, val id: String)

/**
 * Position of an item in a list ordered by name: the server's sort key, then id, both ascending.
 * SQLite compares text byte by byte (`BINARY`), like Postgres `collate "C"` does on the server.
 */
@Serializable
internal data class NameKey(val sortKey: String, val id: String)

/**
 * Position of a conversation in the chat list: the pinned chats lead, then the newest activity, then
 * the id — exactly the order of `get_my_conversations` and of the `conversations` table (ADR 0032).
 *
 * [pinned] has a default so a paging state written before the pin existed still decodes; it then
 * counts as unpinned, which at worst makes the pager refetch the stored tail.
 */
@Serializable
internal data class ConversationKey(
    val pinned: Boolean = false,
    val micros: Long,
    val id: String,
)

/** Pinned conversations first, then newest activity: a smaller key comes first in the list. */
internal val PinnedFirstNewest: Comparator<ConversationKey> =
    compareByDescending<ConversationKey> { it.pinned }
        .thenByDescending { it.micros }
        .thenByDescending { it.id }

/** Newest first: a smaller key comes first in the list. */
internal val NewestFirst: Comparator<TimeKey> =
    compareByDescending<TimeKey> { it.micros }.thenByDescending { it.id }

/** By name: a smaller key comes first in the list. */
internal val ByName: Comparator<NameKey> = Comparator { a, b ->
    compareCodePoints(a.sortKey, b.sortKey).takeIf { it != 0 } ?: a.id.compareTo(b.id)
}

/**
 * Compares by Unicode code point, which is the byte order of UTF-8 used by SQLite and Postgres
 * `collate "C"`. `String.compareTo` compares UTF-16 units instead, which puts characters outside
 * the Basic Multilingual Plane (emoji) before U+E000–U+FFFF.
 */
internal fun compareCodePoints(a: String, b: String): Int {
    val length = minOf(a.length, b.length)
    for (index in 0 until length) {
        val x = a[index]
        val y = b[index]
        if (x == y) continue
        val xSurrogate = x.isSurrogate()
        val ySurrogate = y.isSurrogate()
        // A surrogate encodes a code point above U+FFFF, larger than any other character.
        if (xSurrogate != ySurrogate) return if (xSurrogate) 1 else -1
        return x.compareTo(y)
    }
    return a.length.compareTo(b.length)
}

internal fun TimeKeyRow.toStoredKey(): StoredKey<TimeKey> = StoredKey(id, TimeKey(micros, id))

internal fun ConversationKeyRow.toStoredKey(): StoredKey<ConversationKey> =
    StoredKey(id, ConversationKey(pinned = pinnedAtMicros != null, micros = micros, id = id))

internal fun NameKeyRow.toStoredKey(): StoredKey<NameKey> = StoredKey(id, NameKey(sortKey, id))

/** An item stored on the device, reduced to what reconciling needs. */
internal data class StoredKey<K>(val id: String, val key: K)
