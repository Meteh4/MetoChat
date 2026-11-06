@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.ui.image.pixels
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageBodyUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val DEFAULT_RATIO = 16f / 9f
private const val MIN_RATIO = 0.75f
private const val MAX_RATIO = 1.9f
private const val BADGE_ALPHA = 0.55f

/**
 * The poster frame of a video with its length, and the control for its file: a download button
 * while the video is not on this device, a ring that fills while it arrives, and a play button once
 * it is here — the video itself plays in the media viewer ([onOpen]). Both controls are the chat's
 * glass over the poster, so a video reads as ready or as waiting without a word.
 *
 * [overlay] replaces the control: the upload progress of a message that is still being sent. A
 * video of the user's own ([isOwn]) needs no download: it plays from the network as it always did.
 */
@Composable
internal fun VideoPreview(
    video: MessageBodyUi.Video,
    download: MediaDownloadUi,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    isOwn: Boolean,
    modifier: Modifier = Modifier,
    overlay: (@Composable () -> Unit)? = null,
) {
    val ratio = (video.aspectRatio ?: DEFAULT_RATIO).coerceIn(MIN_RATIO, MAX_RATIO)
    val isReady = isOwn || download is MediaDownloadUi.Downloaded
    val showsControl = overlay == null

    Box(
        modifier = modifier
            .width(MediaBubbleWidth)
            .aspectRatio(ratio)
            .background(Color.Black)
            // Only a video that is here opens; one that is not has its download button to answer.
            .clickable(enabled = enabled && showsControl && isReady, onClick = onOpen),
    ) {
        PictureWithGlassControl(
            hasControl = showsControl,
            modifier = Modifier.fillMaxSize(),
            picture = { VideoPoster(video.thumbnail) },
        ) {
            if (isReady) {
                MetoGlassIconButton(
                    onClick = onOpen,
                    tint = MetoGlassDefaults.chromeTint,
                    enabled = enabled,
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.PlayArrow),
                        contentDescription = stringResource(Res.string.chat_media_video),
                    )
                }
            } else {
                MediaDownloadControl(
                    state = download,
                    enabled = enabled,
                    onDownload = onDownload,
                    onCancel = onCancelDownload,
                )
            }
        }
        if (overlay != null) {
            Box(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.Center) { overlay() }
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

/**
 * The poster frame; a video whose sending device made none shows the black behind it. Decoded at
 * the size the poster is drawn, not the file's own (R-IMG-4, ADR 0064).
 */
@Composable
private fun VideoPoster(thumbnail: MediaSource?) {
    thumbnail?.let { poster ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            AsyncImage(
                model = rememberThumbnail(poster, maxWidth.pixels(), maxHeight.pixels()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
