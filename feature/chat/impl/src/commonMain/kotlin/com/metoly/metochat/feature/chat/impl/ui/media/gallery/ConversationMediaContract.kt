@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.media.gallery

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * The gallery of a conversation (ADR 0029): every photo and video, newest first, by month.
 *
 * @property isLoaded the newest messages have been read once (an empty gallery is then really empty).
 * @property isLoadingOlder older messages are being fetched for more media.
 * @property canLoadOlder older messages (possibly holding media) remain.
 */
@Immutable
@Serializable
internal data class ConversationMediaUi(
    val months: ImmutableList<MediaMonthUi> = persistentListOf(),
    val isLoaded: Boolean = false,
    val isLoadingOlder: Boolean = false,
    val canLoadOlder: Boolean = false,
    val hasFailed: Boolean = false,
) {
    val isEmpty: Boolean get() = isLoaded && months.isEmpty()
}

/** The media of one month, newest first. */
@Immutable
@Serializable
internal data class MediaMonthUi(val label: String, val items: ImmutableList<GalleryItemUi>)

/**
 * One tile of the gallery.
 *
 * @property durationLabel a video's length, `m:ss`; `null` for a photo.
 */
@Immutable
@Serializable
internal data class GalleryItemUi(
    val clientId: String,
    val position: Int,
    val source: MediaSource?,
    val isVideo: Boolean,
    val durationLabel: String?,
) {
    val key: String get() = "$clientId:$position"
}

@Serializable
internal sealed interface ConversationMediaAction {
    /** The grid is near its end: older messages are fetched for more media. */
    @Serializable
    data object LoadOlder : ConversationMediaAction

    @Serializable
    data object Retry : ConversationMediaAction
}
