@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.DeviceMediaThumbnail
import com.metoly.metochat.core.ui.format.MediaFormatter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** The recent photos of the attachment panel. */
@Immutable
@Serializable
internal sealed interface RecentMediaUi {

    /** There is no photo library on this device (desktop), or the panel was never opened. */
    @Serializable
    data object Hidden : RecentMediaUi

    @Serializable
    data object Loading : RecentMediaUi

    /**
     * The app may not read the photos yet. [isDenied]: the user refused, so only the system
     * settings can allow it now.
     */
    @Serializable
    data class NeedsAccess(val isDenied: Boolean) : RecentMediaUi

    /**
     * @property items newest first.
     * @property isLimited only the photos the user selected are shared; they can change that.
     */
    @Serializable
    data class Loaded(val items: ImmutableList<RecentMediaItemUi>, val isLimited: Boolean) : RecentMediaUi
}

/**
 * One cell of the recent photos.
 *
 * @property duration video length (`0:42`), `null` for photos.
 */
@Immutable
@Serializable
internal data class RecentMediaItemUi(
    val id: String,
    val thumbnail: DeviceMediaThumbnail,
    val isVideo: Boolean,
    val duration: String?,
)

internal fun DeviceMedia.toRecentMediaItemUi(): RecentMediaItemUi = RecentMediaItemUi(
    id = id,
    thumbnail = DeviceMediaThumbnail(id),
    isVideo = isVideo,
    duration = durationMillis?.let(MediaFormatter::duration),
)
