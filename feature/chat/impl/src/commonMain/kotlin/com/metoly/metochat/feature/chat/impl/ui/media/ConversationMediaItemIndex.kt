@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import com.metoly.metochat.core.model.message.ConversationMediaItem

/** Lazily indexes one immutable media window for repeated viewer start/current-page lookups. */
internal class ConversationMediaItemIndex {
    private var items: List<ConversationMediaItem>? = null
    private var indicesByKey: Map<String, Int> = emptyMap()

    fun indexOf(items: List<ConversationMediaItem>, key: String): Int? {
        if (items.size < INDEX_THRESHOLD) {
            if (items !== this.items) {
                this.items = items
                indicesByKey = emptyMap()
            }
            return items.indexOfFirst { it.key == key }.takeIf { it >= 0 }
        }
        ensureIndexed(items)
        return indicesByKey[key]
    }

    fun item(items: List<ConversationMediaItem>, key: String): ConversationMediaItem? {
        val index = indexOf(items, key) ?: return null
        return items.getOrNull(index)
    }

    private fun ensureIndexed(items: List<ConversationMediaItem>) {
        if (items === this.items) return
        val next = HashMap<String, Int>(items.size)
        items.forEachIndexed { index, item ->
            if (item.key !in next) next[item.key] = index
        }
        this.items = items
        indicesByKey = next
    }

    private companion object {
        const val INDEX_THRESHOLD = 32
    }
}
