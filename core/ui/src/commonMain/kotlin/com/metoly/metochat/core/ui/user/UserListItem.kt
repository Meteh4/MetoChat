@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.user

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.Image
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.LocalAmbientAvatarImage
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.avatar.avatarAmbientColor
import com.metoly.metochat.core.ui.avatar.avatarPlaceholderColor
import com.metoly.metochat.core.ui.avatar.avatarSampleBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A user row: avatar (with optional online dot), nickname and full name, plus optional trailing
 * actions. Callers provide the container (background, shape, click handling).
 *
 * @param nickname shown as the title, e.g. "@jane".
 * @param fullName optional second line.
 * @param isOnline `null` hides the status dot.
 * @param supportingContent replaces the [fullName] line, e.g. with a message preview.
 * @param groupId the stable group identity, when the leading avatar is a group.
 * @param ambientImageKey the group photo path, so replacing it resets the sampled light.
 */
@Composable
public fun UserListItem(
    nickname: String,
    fullName: String?,
    avatarUrl: String?,
    modifier: Modifier = Modifier,
    isOnline: Boolean? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
    avatar: (@Composable () -> Unit)? = null,
    userId: String? = null,
    groupId: String? = null,
    ambientImageKey: String? = null,
) {
    // The row owns its sample, so recycling a list item or changing a photo cannot reuse another
    // subject's color. Coil still loads the actual image once through the shared image loader.
    var loadedImage by remember(userId, groupId, avatarUrl, ambientImageKey) { mutableStateOf<Image?>(null) }
    val image = loadedImage
    val sampledColor = remember(userId, groupId, avatarUrl, ambientImageKey, image) { mutableStateOf<Color?>(null) }
    LaunchedEffect(image, sampledColor) {
        if (image != null) {
            sampledColor.value = withContext(Dispatchers.Default) {
                runCatching { avatarAmbientColor(avatarSampleBitmap(image)) }.getOrNull()
            }
        }
    }
    val ambientColor = sampledColor.value ?: avatarPlaceholderColor(userId, groupId)
    // Keep text contrast and unread badges intact in light and dark themes.
    val lightAlpha = if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) 0.38f else 0.26f
    Row(
        modifier = modifier
            .drawBehind {
                if (ambientColor != null) {
                    val avatarCenterX = MetoSpacing.md.toPx() + 24.dp.toPx()
                    val centerX = if (layoutDirection == LayoutDirection.Ltr) avatarCenterX else size.width - avatarCenterX
                    val center = Offset(centerX, size.height / 2f)
                    val radius = 150.dp.toPx()
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(ambientColor.copy(alpha = lightAlpha), Color.Transparent),
                            center = center,
                            radius = radius,
                        ),
                        radius = radius,
                        center = center,
                    )
                }
            }
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalAmbientAvatarImage provides { image -> loadedImage = image }) {
            if (avatar != null) {
                avatar()
            } else {
                MetoAvatar(imageUrl = avatarUrl, contentDescription = null, isOnline = isOnline, userId = userId)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = nickname,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (supportingContent != null) {
                supportingContent()
            } else if (fullName != null) {
                Text(
                    text = fullName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke(this)
    }
}
