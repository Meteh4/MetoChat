@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

@Immutable
@Serializable
internal data class MediaViewerUiState(
    val pages: ImmutableList<MediaPageUi> = persistentListOf(),
    val startIndex: Int = 0,
)

@Immutable
@Serializable
internal sealed interface MediaPageUi {

    @Serializable
    data class Image(val source: MediaSource) : MediaPageUi

    /**
     * @property playableUri `null` while the streaming URL is fetched.
     * @property isUnavailable the URL could not be fetched.
     */
    @Serializable
    data class Video(
        val thumbnail: MediaSource?,
        val playableUri: String? = null,
        val isUnavailable: Boolean = false,
    ) : MediaPageUi
}
