package com.metoly.metochat.core.model.giphy

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A GIPHY sticker returned for a picker session. URLs and analytics tokens are ephemeral only. */
@Serializable
public data class GiphySticker(
    public val id: String,
    public val title: String,
    @Transient public val previewUrl: String? = null,
    @Transient public val previewFallbackUrl: String? = null,
    @Transient public val mediaUrl: String? = null,
    @Transient public val fallbackMediaUrls: List<String> = emptyList(),
    @Transient public val pageUrl: String? = null,
    public val attributionName: String? = null,
    @Transient public val attributionUrl: String? = null,
    @Transient public val analytics: GiphyStickerAnalytics? = null,
)

/** GIPHY's per-action URLs; callers register these directly and never construct or rewrite them. */
@Serializable
public data class GiphyStickerAnalytics(
    @Transient public val onLoadUrl: String? = null,
    @Transient public val onClickUrl: String? = null,
    @Transient public val onSendUrl: String? = null,
)
