@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.sticker.BoundedLruCache

private const val MAX_TRACKED_PHOTOS = 300

/**
 * Remembers which [MediaSource]s have already decoded successfully once in this process, so a
 * photo tile recomposed from scratch — a list row that virtualization recycled and later brought
 * back, or a chat reopened in the same session — can tell up front that Coil's memory/disk cache
 * (R-IMG-2) will answer it at once. [ResolvingPhoto] uses this to skip its arrival fade for such a
 * photo instead of replaying it every time, as though the photo had just come in over the network.
 *
 * Read and written from the UI dispatcher only (Compose's apply thread), exactly like
 * [BoundedLruCache] itself, so this needs no synchronization. Bounded so a long session scrolling
 * through thousands of distinct photos cannot grow this without limit.
 */
internal object SeenPhotoSources {
    private val seen = BoundedLruCache<MediaSource, Boolean>(
        maxEntries = MAX_TRACKED_PHOTOS,
        maxWeight = MAX_TRACKED_PHOTOS.toLong(),
        weightOf = { 1L },
    )

    fun hasAppeared(source: MediaSource): Boolean = seen.get(source) == true

    fun markAppeared(source: MediaSource) {
        seen.put(source, true)
    }
}
