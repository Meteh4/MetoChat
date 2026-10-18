@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaSource
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** Original bytes of a currently visible uploaded sticker, ready for the decoder when needed. */
@Immutable
@Serializable
internal data class StickerAssetUi(
    val messageKey: String,
    val source: MediaSource,
    val isLoading: Boolean = false,
    @Transient val mediaBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StickerAssetUi &&
            messageKey == other.messageKey &&
            source == other.source &&
            isLoading == other.isLoading &&
            mediaBytes contentEquals other.mediaBytes

    override fun hashCode(): Int {
        var result = messageKey.hashCode()
        result = 31 * result + source.hashCode()
        result = 31 * result + isLoading.hashCode()
        result = 31 * result + mediaBytes.contentHashCode()
        return result
    }
}
