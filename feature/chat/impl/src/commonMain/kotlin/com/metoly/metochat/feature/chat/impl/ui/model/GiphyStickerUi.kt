@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers

/** A GIPHY search result held only while the sticker picker is open. */
@Immutable
@Serializable
internal data class GiphyStickerUi(
    val id: String,
    val title: String,
    @Transient val previewUrl: String? = null,
    @Transient val previewFallbackUrl: String? = null,
    val attributionName: String? = null,
    @Transient val attributionUrl: String? = null,
    @Transient val onLoadUrl: String? = null,
    @Transient val onClickUrl: String? = null,
    @Transient val onSendUrl: String? = null,
    val isLoading: Boolean = false,
    val isUnavailable: Boolean = false,
    @Transient val mediaBytes: ByteArray? = null,
)

/** Sticker-picker state; dismissing the picker clears results and their provider URLs. */
@Immutable
@Serializable
internal data class GiphyStickerPickerUiState(
    val query: String = "",
    val stickers: ImmutableList<GiphyStickerUi> = persistentListOf(),
    val isLoading: Boolean = false,
    val error: GiphyStickerPickerErrorUi? = null,
)

@Serializable
internal enum class GiphyStickerPickerErrorUi {
    NotConfigured,
    RateLimited,
    Unavailable,
}

/**
 * Transient data for a GIPHY message currently composed in the visible timeline. The media bytes
 * are intentionally transient: they are not serialized into saved state, the outbox, or storage.
 */
@Immutable
@Serializable
internal data class GiphyStickerAssetUi(
    val messageKey: String,
    val id: String,
    val title: String,
    val attributionName: String? = null,
    val isLoading: Boolean = false,
    val error: GiphyStickerAssetErrorUi? = null,
    @Transient val mediaBytes: ByteArray? = null,
    @Transient val fallbackMediaUrls: List<String> = emptyList(),
)

@Serializable
internal enum class GiphyStickerAssetErrorUi {
    NotConfigured,
    NotFound,
    Unavailable,
}
