@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledSticker
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import kotlinx.collections.immutable.ImmutableList

/**
 * What the picker's shelf can open: the recent stickers, the ones shipped with the app, or one
 * of the user's packs. Kept as a string key so the choice survives configuration changes.
 */
internal sealed interface StickerSection {
    val key: String

    data object Recent : StickerSection {
        override val key: String = RECENT_KEY
    }

    data object Included : StickerSection {
        override val key: String = INCLUDED_KEY
    }

    data class Pack(val packId: String) : StickerSection {
        override val key: String = packId
    }

    companion object {
        private const val RECENT_KEY = "recent"
        private const val INCLUDED_KEY = "included"

        fun fromKey(key: String): StickerSection = when (key) {
            RECENT_KEY -> Recent
            INCLUDED_KEY -> Included
            else -> Pack(key)
        }

        /**
         * Where the picker opens: the pack it was last on, else the recent stickers when there
         * are any, else the first pack, else the included ones — never an empty page first.
         */
        fun initial(packs: List<StickerPackUi>, recents: List<StickerRef>, activePackId: String?): StickerSection {
            val active = packs.firstOrNull { it.id == activePackId }
            return when {
                active != null -> Pack(active.id)
                recents.isNotEmpty() -> Recent
                packs.isNotEmpty() -> Pack(packs.first().id)
                else -> Included
            }
        }
    }
}

/** One sticker the grid can show, from either source. */
internal sealed interface StickerTile {
    val key: String
    val ref: StickerRef

    data class Library(val item: StickerPackItemUi) : StickerTile {
        override val key: String get() = "library:${item.id}"
        override val ref: StickerRef get() = StickerRef.Library(item.packId, item.id)
    }

    data class Bundled(val sticker: BundledSticker) : StickerTile {
        override val key: String get() = "bundled:${sticker.id}"
        override val ref: StickerRef get() = StickerRef.Bundled(sticker.id)
    }
}

/** Indexes the library stickers in pack order; duplicate ids keep the old first-match behavior. */
internal class StickerPackItemIndex(packs: List<StickerPackUi>) {
    private val itemsByRef = HashMap<StickerRef.Library, StickerPackItemUi>()

    init {
        val seenPackIds = HashSet<String>()
        for (pack in packs) {
            if (!seenPackIds.add(pack.id)) continue
            for (item in pack.stickers) {
                val ref = StickerRef.Library(pack.id, item.id)
                if (ref !in itemsByRef) itemsByRef[ref] = item
            }
        }
    }

    operator fun get(ref: StickerRef.Library): StickerPackItemUi? = itemsByRef[ref]
}

/** The recent references as tiles, skipping any this version cannot show. */
internal fun recentTiles(recents: ImmutableList<StickerRef>, packs: ImmutableList<StickerPackUi>): List<StickerTile> {
    if (recents.isEmpty()) return emptyList()
    val libraryItems = StickerPackItemIndex(packs)
    val tiles = ArrayList<StickerTile>(recents.size)
    for (ref in recents) {
        when (ref) {
            is StickerRef.Bundled -> BundledStickers.find(ref.id)?.let { tiles.add(StickerTile.Bundled(it)) }
            is StickerRef.Library -> libraryItems[ref]?.let { tiles.add(StickerTile.Library(it)) }
        }
    }
    return tiles
}
