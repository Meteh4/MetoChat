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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoPresenceColors
import org.jetbrains.compose.resources.painterResource

private const val STATUS_DOT_FRACTION = 0.14f
private const val PLACEHOLDER_ICON_FRACTION = 0.2f
private val StatusDotGap = 2.dp

/**
 * Circular user avatar (R-IMG-8): the only place that loads profile pictures.
 *
 * Shows a person glyph until/unless [imageUrl] loads. With [isOnline] non-null, a status dot sits
 * on the bottom-end edge inside a transparent ring that is *cut out* of the avatar
 * ([BlendMode.Clear] on an offscreen layer), so it reads well on any background.
 */
@Composable
public fun MetoAvatar(
    imageUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    isOnline: Boolean? = null,
) {
    Box(
        modifier = modifier
            .size(size)
            .then(if (isOnline != null) Modifier.statusDot(isOnline) else Modifier),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Person),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxSize().padding(size * PLACEHOLDER_ICON_FRACTION),
            )
            if (imageUrl != null) {
                // Fixed size (R-IMG-4); no crossfade in lists (R-IMG-7, Coil default).
                AsyncImage(
                    model = imageUrl,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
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
        val dotRadius = size.minDimension * STATUS_DOT_FRACTION
        val center = Offset(x = size.width - dotRadius, y = size.height - dotRadius)
        drawCircle(color = Color.Black, radius = dotRadius + StatusDotGap.toPx(), center = center, blendMode = BlendMode.Clear)
        drawCircle(
            color = if (isOnline) MetoPresenceColors.Online else MetoPresenceColors.Offline,
            radius = dotRadius,
            center = center,
        )
    }
