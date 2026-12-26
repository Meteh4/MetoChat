@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import com.metoly.metochat.core.model.sticker.RecentSticker
import com.metoly.metochat.core.model.sticker.StickerRef

/**
 * Keeps bundled recents and library recents that still exist, without nested pack/sticker scans.
 *
 * The lookup set costs one pass over the available stickers; each recent then uses a hash lookup
 * instead of scanning every pack and all of each pack's stickers. Recents stay newest-first and
 * duplicates are preserved, matching the source flow's semantics.
 */
internal fun validRecentStickerRefs(
    packs: List<StickerPackUi>,
    recents: List<RecentSticker>,
): List<StickerRef> {
    if (recents.isEmpty()) return emptyList()

    val available = HashSet<StickerRef.Library>()
    for (pack in packs) {
        for (sticker in pack.stickers) {
            available.add(StickerRef.Library(packId = pack.id, stickerId = sticker.id))
        }
    }

    val kept = ArrayList<StickerRef>(recents.size)
    for (recent in recents) {
        when (val ref = recent.ref) {
            is StickerRef.Bundled -> kept.add(ref)
            is StickerRef.Library -> if (ref in available) kept.add(ref)
        }
    }
    return kept
}
