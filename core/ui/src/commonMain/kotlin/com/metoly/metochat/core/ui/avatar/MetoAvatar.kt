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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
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
    val context = LocalPlatformContext.current
    val inlineRequest = if (imageSource == null && imageUrl?.startsWith("data:image/png;base64,") == true) {
        // MLS group photos are inline authenticated content, not public image URLs. Never put
        // their bytes or data-URI keys in Coil's disk or shared memory cache across a sign-out.
        // Keep only a stable request for the lifetime of this visible composable.
        remember(context, imageUrl) {
            ImageRequest.Builder(context).data(imageUrl)
                .diskCachePolicy(CachePolicy.DISABLED).memoryCachePolicy(CachePolicy.DISABLED).build()
        }
    } else null
    val imageModel: Any? = imageSource ?: inlineRequest ?: imageUrl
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
                // Fixed size (R-IMG-4); no crossfade in lists (R-IMG-7, Coil default).
                AsyncImage(
                    model = imageModel,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state -> ambientImageCallback?.invoke(state.result.image) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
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
