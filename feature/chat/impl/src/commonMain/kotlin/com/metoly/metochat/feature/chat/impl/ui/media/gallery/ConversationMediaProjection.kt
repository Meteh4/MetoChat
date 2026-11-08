@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import com.metoly.metochat.core.model.message.ConversationMedia
import com.metoly.metochat.core.model.message.ConversationMediaItem
import com.metoly.metochat.core.model.message.MediaFile
import com.metoly.metochat.core.model.message.isVisual
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.core.ui.time.MetoDateTimeFormatter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone

/** Media-derived gallery content; independent of the loading flags updated during pagination. */
internal data class ConversationMediaGallerySnapshot(
    val months: ImmutableList<MediaMonthUi> = persistentListOf(),
    val isLoaded: Boolean = false,
    val hasOlderMessages: Boolean = false,
)

/** Projects the newest-first media window into ordered visual-media month groups. */
internal fun ConversationMedia.toGallerySnapshot(timeZone: TimeZone): ConversationMediaGallerySnapshot {
    val groups = linkedMapOf<Pair<Int, Month>, MonthBucket>()
    for (item in items) {
        if (!item.file.isVisual) continue
        val date = MetoDateTimeFormatter.localDate(item.sentAt, timeZone)
        val key = date.year to date.month
        val bucket = groups.getOrPut(key) { MonthBucket(date, mutableListOf()) }
        bucket.items += item
    }

    val months = groups.values.map { bucket ->
        MediaMonthUi(
            label = MetoDateTimeFormatter.monthYear(bucket.firstDate),
            items = bucket.items.map { it.toGalleryItem() }.toImmutableList(),
        )
    }.toImmutableList()
    return ConversationMediaGallerySnapshot(
        months = months,
        isLoaded = isLoaded,
        hasOlderMessages = hasOlderMessages,
    )
}

private data class MonthBucket(
    val firstDate: LocalDate,
    val items: MutableList<ConversationMediaItem>,
)

private fun ConversationMediaItem.toGalleryItem(): GalleryItemUi = when (val file = file) {
    is MediaFile.Photo -> GalleryItemUi(clientId.value, position, file.image.source, isVideo = false, durationLabel = null)
    is MediaFile.Video -> GalleryItemUi(
        clientId = clientId.value,
        position = position,
        source = file.video.thumbnail,
        isVideo = true,
        durationLabel = file.video.durationMillis?.let(MediaFormatter::duration),
    )
    is MediaFile.Voice, is MediaFile.Audio ->
        GalleryItemUi(clientId.value, position, null, isVideo = false, durationLabel = null)
}
