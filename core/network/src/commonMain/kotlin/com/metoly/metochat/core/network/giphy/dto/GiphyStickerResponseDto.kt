package com.metoly.metochat.core.network.giphy.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** GIPHY's `/v1/stickers/search`, `/trending`, and `/{id}` response envelope. */
@Serializable
public data class GiphyStickerResponseDto(
    public val data: List<GiphyStickerDto> = emptyList(),
)

@Serializable
public data class GiphyStickerByIdResponseDto(
    public val data: GiphyStickerDto? = null,
)

@Serializable
public data class GiphyStickerDto(
    public val id: String = "",
    public val title: String = "",
    public val url: String? = null,
    public val source: String? = null,
    @SerialName("source_post_url") public val sourcePostUrl: String? = null,
    public val username: String? = null,
    public val user: GiphyUserDto? = null,
    public val images: GiphyStickerImagesDto? = null,
    public val analytics: GiphyStickerAnalyticsDto? = null,
)

@Serializable
public data class GiphyUserDto(
    public val username: String? = null,
    @SerialName("display_name") public val displayName: String? = null,
    @SerialName("profile_url") public val profileUrl: String? = null,
)

@Serializable
public data class GiphyStickerImagesDto(
    @SerialName("fixed_width_still") public val fixedWidthStill: GiphyRenditionDto? = null,
    @SerialName("fixed_height_still") public val fixedHeightStill: GiphyRenditionDto? = null,
    @SerialName("fixed_width") public val fixedWidth: GiphyRenditionDto? = null,
    @SerialName("fixed_height") public val fixedHeight: GiphyRenditionDto? = null,
    @SerialName("downsized_large") public val downsizedLarge: GiphyRenditionDto? = null,
    public val original: GiphyRenditionDto? = null,
)

@Serializable
public data class GiphyRenditionDto(
    public val url: String? = null,
    public val webp: String? = null,
)

@Serializable
public data class GiphyStickerAnalyticsDto(
    public val onload: GiphyAnalyticsActionDto? = null,
    public val onclick: GiphyAnalyticsActionDto? = null,
    /** GIPHY's API uses the field name `onsent` for the send action. */
    public val onsent: GiphyAnalyticsActionDto? = null,
)

@Serializable
public data class GiphyAnalyticsActionDto(
    public val url: String? = null,
)
