@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.avatar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Scale
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoPresenceColors
import com.metoly.metochat.core.model.media.MediaSource
import org.jetbrains.compose.resources.painterResource

private const val STATUS_DOT_FRACTION = 0.14f
private const val PLACEHOLDER_ICON_FRACTION = 0.2f
// The bottom-end point of the circular avatar, independent of the capped dot size.
private const val STATUS_DOT_CENTER_FRACTION = 0.85f
private val StatusDotGap = 2.dp
private val MaxStatusDotRadius = 8.dp

// Light, distinct surfaces paired with a dark glyph for contrast in either theme.
private val PersonAvatarColors = listOf(
    Color(0xFFF1C6C4), Color(0xFFFFD4AC), Color(0xFFE9D99F), Color(0xFFBDE1C4),
    Color(0xFFB9DFDF), Color(0xFFC1D9F4), Color(0xFFD6CBF0), Color(0xFFF0C7DC),
)
internal fun avatarPaletteColor(key: String): Color = PersonAvatarColors[personAvatarColorIndex(key)]

private val PersonAvatarGlyph = Color(0xFF242631)

/** Stable across platforms and sessions; never derive this from a mutable display name. */
internal fun personAvatarColorIndex(userId: String): Int {
    var hash = 2166136261u
    userId.forEach { character -> hash = (hash xor character.code.toUInt()) * 16777619u }
    return (hash % PersonAvatarColors.size.toUInt()).toInt()
}

internal fun avatarColorKey(userId: String?, groupId: String?, hasCustomPlaceholder: Boolean): String? =
    groupId?.takeIf(String::isNotBlank)
        ?: userId?.takeIf { it.isNotBlank() && !hasCustomPlaceholder }

/**
 * Circular user or group avatar (R-IMG-8): the shared component that loads avatar images.
 *
 * Shows [placeholderPainter] (or a person glyph) until/unless [imageUrl] or [imageSource] loads.
 * [MediaSource.Remote] values use the app's authenticated Coil interceptor; with [isOnline]
 * non-null, a status dot sits on the bottom-end edge inside a transparent ring that is *cut out*
 * of the avatar ([BlendMode.Clear] on an offscreen layer), so it reads well on any background.
 * [userId] or [groupId] selects a stable placeholder color; unknown identities stay neutral.
 */
@Composable
public fun MetoAvatar(
    imageUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    isOnline: Boolean? = null,
    imageSource: MediaSource? = null,
    placeholderPainter: Painter? = null,
    userId: String? = null,
    groupId: String? = null,
) {
    val ambientImageCallback = LocalAmbientAvatarImage.current
    val imageModel: Any? = imageSource ?: imageUrl
    // Group and user identities are explicit; loading and not-yet-created groups stay neutral.
    val colorKey = avatarColorKey(userId, groupId, placeholderPainter != null)
    val placeholderColor = colorKey?.let(::avatarPaletteColor)
    Box(
        modifier = modifier
            .size(size)
            .then(if (isOnline != null) Modifier.statusDot(isOnline) else Modifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(placeholderColor ?: MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = placeholderPainter ?: painterResource(MetoIcons.Person),
                contentDescription = null,
                tint = if (placeholderColor != null) PersonAvatarGlyph else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize().padding(size * PLACEHOLDER_ICON_FRACTION),
            )
            if (imageModel != null) {
                // A modifier alone does not size a decode: the request has to say it, or an avatar
                // of 48 dp is decoded at the photo's own 2048 px (R-IMG-4, ADR 0064). No crossfade
                // in lists (R-IMG-7, Coil default).
                AsyncImage(
                    model = rememberAvatarRequest(imageModel, size),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state -> ambientImageCallback?.invoke(state.result.image) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** [model] decoded at the [size] the avatar is drawn at, covering it. */
@Composable
private fun rememberAvatarRequest(model: Any, size: Dp): ImageRequest {
    val context = LocalPlatformContext.current
    val pixels = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    return remember(context, model, pixels) {
        ImageRequest.Builder(context).data(model).size(pixels, pixels).scale(Scale.FILL).build()
    }
}

private fun Modifier.statusDot(isOnline: Boolean): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val dotRadius = (size.minDimension * STATUS_DOT_FRACTION).coerceAtMost(MaxStatusDotRadius.toPx())
        val center = Offset(x = size.width * STATUS_DOT_CENTER_FRACTION, y = size.height * STATUS_DOT_CENTER_FRACTION)
        drawCircle(color = Color.Black, radius = dotRadius + StatusDotGap.toPx(), center = center, blendMode = BlendMode.Clear)
        drawCircle(
            color = if (isOnline) MetoPresenceColors.Online else MetoPresenceColors.Offline,
            radius = dotRadius,
            center = center,
        )
    }
