@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

class StickerSectionTest {

    private fun item(packId: String, id: String, name: String = id) = StickerPackItemUi(
        id = id,
        packId = packId,
        name = name,
        uri = "file://$packId/$id.webp",
        mimeType = "image/webp",
        sizeBytes = 1L,
        position = 0,
    )

    private fun pack(id: String, vararg items: StickerPackItemUi) = StickerPackUi(
        id = id,
        name = id,
        stickers = items.toList().toImmutableList(),
    )

    @Test
    fun libraryRecentsUseIndexedLookupsAndPreserveOrderAndDuplicates() {
        val packs = persistentListOf(
            pack("p", item("stale-pack", "s", "first"), item("p", "s", "duplicate")),
            pack("p", item("p", "s", "later-pack")),
        )
        val recents = persistentListOf(
            StickerRef.Library("p", "s"),
            StickerRef.Library("missing", "s"),
            StickerRef.Library("p", "s"),
        )

        val tiles = recentTiles(recents, packs)

        assertEquals(listOf("first", "first"), tiles.map { (it as StickerTile.Library).item.name })
    }

    @Test
    fun onlyTheFirstPackWithAnIdCanSupplyItsSticker() {
        val packs = persistentListOf(
            pack("p", item("p", "other")),
            pack("p", item("p", "wanted")),
        )

        assertTrue(recentTiles(persistentListOf(StickerRef.Library("p", "wanted")), packs).isEmpty())
    }

    @Test
    fun stickerIdentityRemainsScopedToItsPack() {
        val packs = persistentListOf(
            pack("pack-a", item("pack-a", "shared", "A")),
            pack("pack-b", item("pack-b", "shared", "B")),
        )

        val tiles = recentTiles(persistentListOf(StickerRef.Library("pack-b", "shared")), packs)

        assertEquals("B", (tiles.single() as StickerTile.Library).item.name)
    }

    @Test
    fun bundledLookupUsesKnownIdsAndDropsUnknownOnes() {
        val tiles = recentTiles(
            persistentListOf(StickerRef.Bundled("heart"), StickerRef.Bundled("future-sticker")),
            persistentListOf(),
        )

        assertEquals(1, tiles.size)
        assertEquals(BundledStickers.find("heart"), (tiles.single() as StickerTile.Bundled).sticker)
    }

    @Test
    fun emptyRecentsReturnWithoutProducingTiles() {
        assertTrue(recentTiles(persistentListOf(), persistentListOf(pack("p", item("p", "s")))).isEmpty())
    }
}
