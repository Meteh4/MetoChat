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
)
