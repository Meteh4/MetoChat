package com.metoly.metochat.core.data.giphy

import com.metoly.metochat.core.model.giphy.GiphySticker
import com.metoly.metochat.core.model.giphy.GiphyStickerAnalytics
import com.metoly.metochat.core.network.giphy.dto.GiphyStickerDto

/** Maps a provider response without changing its content order or rewriting any returned URL. */
internal fun GiphyStickerDto.toDomain(): GiphySticker {
    val images = images
    val user = user
    val actions = analytics
    // The picker uses fixed-size transparent WebP, never GIF/MP4 or a still JPEG.
    val previewWebp = images?.fixedWidth?.webp ?: images?.fixedHeight?.webp
    val previewFallbackWebp = images?.fixedHeight?.webp?.takeIf { it != previewWebp }
        ?: images?.fixedWidth?.webp?.takeIf { it != previewWebp }
    val preferredMediaWebp = listOfNotNull(
        images?.original?.webp,
        images?.downsizedLarge?.webp,
        images?.fixedWidth?.webp,
        images?.fixedHeight?.webp,
    ).distinct()
    return GiphySticker(
        id = id,
        title = title.ifBlank { user?.displayName.orEmpty() },
        previewUrl = previewWebp,
        previewFallbackUrl = previewFallbackWebp,
        // Prefer GIPHY's original WebP; the renderer can retry lower-size WebP renditions if needed.
        mediaUrl = preferredMediaWebp.firstOrNull(),
        fallbackMediaUrls = preferredMediaWebp.drop(1),
        pageUrl = url,
        attributionName = user?.displayName?.takeIf { it.isNotBlank() }
            ?: user?.username?.takeIf { it.isNotBlank() }
            ?: username?.takeIf { it.isNotBlank() },
        attributionUrl = user?.profileUrl ?: sourcePostUrl ?: source,
        analytics = actions?.let {
            GiphyStickerAnalytics(
                onLoadUrl = it.onload?.url,
                onClickUrl = it.onclick?.url,
                onSendUrl = it.onsent?.url,
            )
        },
    )
}
