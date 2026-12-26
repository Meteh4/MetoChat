@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerRef
import kotlinx.collections.immutable.toImmutableList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StickerRecentsTest {

    private fun pack(id: String, stickerIds: List<String>) = StickerPackUi(
        id = id,
        name = id,
        stickers = stickerIds.mapIndexed { index, stickerId ->
            StickerPackItemUi(
                id = stickerId,
                packId = id,
                name = stickerId,
                uri = "file://$id/$stickerId.webp",
                mimeType = "image/webp",
                sizeBytes = 1L,
                position = index,
            )
        }.toImmutableList(),
    )

    private fun recent(ref: StickerRef, usedAt: Long = 0L) = RecentSticker(ref, usedAt)

    /** The previous nested any/filter implementation, used as a straightforward oracle. */
    private fun original(packs: List<StickerPackUi>, recents: List<RecentSticker>) =
        recents.map { it.ref }.filter { ref ->
            when (ref) {
                is StickerRef.Bundled -> true
                is StickerRef.Library -> packs.any { pack ->
                    pack.id == ref.packId && pack.stickers.any { it.id == ref.stickerId }
                }
            }
        }

    @Test
    fun emptyRecentsReturnAnEmptyList() {
        assertTrue(validRecentStickerRefs(packs = listOf(pack("p", listOf("s"))), recents = emptyList()).isEmpty())
    }

    @Test
    fun emptyLibraryKeepsOnlyBundledRecents() {
        val recents = listOf(
            recent(StickerRef.Library("gone", "s")),
            recent(StickerRef.Bundled("builtin")),
        )
        assertEquals(listOf(StickerRef.Bundled("builtin")), validRecentStickerRefs(emptyList(), recents))
    }

    @Test
    fun validLibraryStickerAndBundledStickerAreKept() {
        val packs = listOf(pack("pack-a", listOf("sticker-a", "sticker-b")))
        val recents = listOf(
            recent(StickerRef.Library("pack-a", "sticker-b")),
            recent(StickerRef.Bundled("wave")),
        )
        assertEquals(recents.map { it.ref }, validRecentStickerRefs(packs, recents))
    }

    @Test
    fun missingPackOrStickerIsDropped() {
        val packs = listOf(pack("pack-a", listOf("sticker-a")))
        val recents = listOf(
            recent(StickerRef.Library("missing-pack", "sticker-a")),
            recent(StickerRef.Library("pack-a", "missing-sticker")),
            recent(StickerRef.Library("pack-a", "sticker-a")),
        )
        assertEquals(listOf(StickerRef.Library("pack-a", "sticker-a")), validRecentStickerRefs(packs, recents))
    }

    @Test
    fun stickerIdsAreScopedToTheirParentPack() {
        val packs = listOf(pack("pack-a", listOf("shared")), pack("pack-b", listOf("other")))
        val recents = listOf(
            recent(StickerRef.Library("pack-b", "shared")),
            recent(StickerRef.Library("pack-a", "shared")),
        )
        assertEquals(listOf(StickerRef.Library("pack-a", "shared")), validRecentStickerRefs(packs, recents))
    }

    @Test
    fun recentsKeepNewestFirstOrderAndDuplicateUses() {
        val packs = listOf(pack("p", listOf("a", "b")))
        val recents = listOf(
            recent(StickerRef.Library("p", "b"), usedAt = 30),
            recent(StickerRef.Bundled("x"), usedAt = 20),
            recent(StickerRef.Library("p", "b"), usedAt = 10),
            recent(StickerRef.Library("p", "missing"), usedAt = 5),
        )
        assertEquals(recents.take(3).map { it.ref }, validRecentStickerRefs(packs, recents))
    }

    @Test
    fun validityUsesThePackIdAndStickerIdOnly() {
        val item = StickerPackItemUi(
            id = "s",
            packId = "stale-parent-id",
            name = "s",
            uri = "file://s.webp",
            mimeType = "image/webp",
            sizeBytes = 1L,
            position = 0,
        )
        val packs = listOf(StickerPackUi("current-pack", "current", listOf(item).toImmutableList()))
        val recents = listOf(recent(StickerRef.Library("current-pack", "s")))
        assertEquals(listOf(StickerRef.Library("current-pack", "s")), validRecentStickerRefs(packs, recents))
    }

    @Test
    fun emptyPacksAndPacksWithoutStickersDoNotKeepLibraryRecents() {
        val recents = listOf(recent(StickerRef.Library("empty", "s")))
        assertTrue(validRecentStickerRefs(listOf(pack("empty", emptyList())), recents).isEmpty())
        assertTrue(validRecentStickerRefs(emptyList(), recents).isEmpty())
    }

    @Test
    fun randomizedInputsMatchTheOriginalNestedScan() {
        var seed = 3601
        fun next(limit: Int): Int {
            seed = (seed * 1_103_515_245 + 12_345) and 0x7fffffff
            return seed % limit
        }
        repeat(2_000) { case ->
            val packs = List(next(8)) { packIndex ->
                pack("p$packIndex", List(next(8)) { stickerIndex -> "s$stickerIndex" })
            }
            val recents = List(next(18)) { index ->
                val ref = if (next(4) == 0) {
                    StickerRef.Bundled("b${next(5)}")
                } else {
                    StickerRef.Library("p${next(9)}", "s${next(9)}")
                }
                recent(ref, usedAt = index.toLong())
            }
            assertEquals(original(packs, recents), validRecentStickerRefs(packs, recents), "case $case")
        }
    }
}
