@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.metoly.metochat.core.model.media.MlsMediaPath
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_video
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloadUi
import com.metoly.metochat.feature.chat.impl.ui.media.MediaDownloads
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
 * [overlay] replaces the control: the upload progress of a message that is still being sent. An
 * own confirmed MLS video opens through the verified local playback-copy path rather than streaming
 * its ciphertext as video. Its optional poster likewise waits for a locally opened image.
 */
@Composable
internal fun VideoPreview(
    video: MessageBodyUi.Video,
    download: MediaDownloadUi,
    enabled: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    downloads: MediaDownloads,
    onDownloadPoster: (MediaSource.Remote) -> Unit,
    isOwn: Boolean,
    modifier: Modifier = Modifier,
    overlay: (@Composable () -> Unit)? = null,
) {
    val ratio = (video.aspectRatio ?: DEFAULT_RATIO).coerceIn(MIN_RATIO, MAX_RATIO)
    val mlsPoster = (video.thumbnail as? MediaSource.Remote)
        ?.takeIf { it.path.startsWith(MlsMediaPath.PREFIX) }
    val posterState = mlsPoster?.let(downloads::stateOf)
    LaunchedEffect(mlsPoster, posterState) {
        if (mlsPoster != null && posterState == MediaDownloadUi.NotDownloaded) onDownloadPoster(mlsPoster)
    }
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
            picture = { VideoPoster(posterForDisplay(video.thumbnail, posterState)) },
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
                MediaDownloadControl(state = download, enabled = enabled, onDownload = onDownload)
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

/** Never give Coil an MLS ciphertext URL; only the locally opened poster is renderable. */
internal fun posterForDisplay(poster: MediaSource?, download: MediaDownloadUi?): MediaSource? =
    if ((poster as? MediaSource.Remote)?.path?.startsWith(MlsMediaPath.PREFIX) == true) {
        (download as? MediaDownloadUi.Downloaded)?.localPath?.let(MediaSource::Local)
    } else poster

/** The poster frame; a video whose sending device made none shows the black behind it. */
@Composable
private fun VideoPoster(thumbnail: MediaSource?) {
    thumbnail?.let { poster ->
        AsyncImage(
            model = poster,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
