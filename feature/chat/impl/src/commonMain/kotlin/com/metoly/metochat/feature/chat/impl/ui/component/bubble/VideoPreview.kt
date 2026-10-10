package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val DEFAULT_RATIO = 16f / 9f
private const val MIN_RATIO = 0.75f
private const val MAX_RATIO = 1.9f
private const val BADGE_ALPHA = 0.55f
private val PlayButtonSize = 52.dp

/**
 * The poster frame of a video with a play button and its length. The video itself plays in the
 * media viewer ([onOpen]). [overlay] replaces the play button (upload progress).
 */
@Composable
internal fun VideoPreview(
    video: MessageBodyUi.Video,
    enabled: Boolean,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    overlay: (@Composable () -> Unit)? = null,
) {
    val ratio = (video.aspectRatio ?: DEFAULT_RATIO).coerceIn(MIN_RATIO, MAX_RATIO)
    Box(
        modifier = modifier
            .width(MediaBubbleWidth)
            .aspectRatio(ratio)
            .background(Color.Black)
            .clickable(enabled = enabled, onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        video.thumbnail?.let { thumbnail ->
            AsyncImage(
                model = thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (overlay != null) {
            overlay()
        } else {
            Box(
                modifier = Modifier.size(PlayButtonSize).background(Color.Black.copy(alpha = BADGE_ALPHA), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.PlayArrow),
                    contentDescription = stringResource(Res.string.chat_media_video),
                    tint = Color.White,
                )
            }
        }
        video.durationLabel?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(MetoSpacing.sm)
                    .background(Color.Black.copy(alpha = BADGE_ALPHA), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
            )
        }
    }
}
