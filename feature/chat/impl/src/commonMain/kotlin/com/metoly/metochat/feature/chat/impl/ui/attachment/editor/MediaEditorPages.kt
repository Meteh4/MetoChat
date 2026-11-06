@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.media.MediaContentUi
import com.metoly.metochat.feature.chat.impl.ui.media.PlaybackWindow
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPage
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPlayback
import com.metoly.metochat.feature.chat.impl.ui.media.ZoomablePhoto
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import org.jetbrains.compose.resources.painterResource

/**
 * One page of the media editor's pager. It shows the photo as it will be sent (edits rendered),
 * zoomable like the media viewer's, or the video playing while it is the settled page: the part
 * of it that is sent, with or without its sound, as its [StagedAttachmentUi.videoEdits] say. Both
 * come from the media viewer, so what is about to be sent looks like what was sent.
 */
@Composable
internal fun MediaEditorPage(
    attachment: StagedAttachmentUi,
    isCurrent: () -> Boolean,
    onVideoActiveChange: (playback: VideoPlayback, isActive: Boolean) -> Unit,
    // The preview has no scrolling behind the caption, so a tap on the page is the way out of the
    // keyboard there; the editor's page has no tap of its own to lose.
    onTap: () -> Unit = {},
) {
    val uri = attachment.file.uri
    when (attachment.kind) {
        AttachmentKind.Video -> VideoPage(
            video = remember(uri) { MediaContentUi.Video(thumbnail = null, playableUri = uri) },
            isCurrent = isCurrent,
            quarterTurns = 0,
            onTap = onTap,
            onNeedPlayableUri = {},
            onActiveChange = onVideoActiveChange,
            window = attachment.videoEdits?.playbackWindow,
            muted = attachment.videoEdits?.muted == true,
        )
        else -> ZoomablePhoto(
            photo = remember(uri) { MediaContentUi.Photo(MediaSource.Local(uri), width = null, height = null) },
            quarterTurns = 0,
            onTap = onTap,
        )
    }
}

/** The kept part of the video as the player's window; `null` when the whole video is kept. */
internal val VideoEditsUi.playbackWindow: PlaybackWindow?
    get() = if (isTrimmed) PlaybackWindow(trimStartMillis, trimEndMillis) else null

/**
 * A staged photo or video as a small cover-cropped tile. A video shows the frame where the kept
 * part starts ([poster]) under the play glyph, or the glyph on a dark tile until it is read.
 */
@Composable
internal fun MediaThumbnail(attachment: StagedAttachmentUi, poster: VideoFrameUi?, modifier: Modifier = Modifier) {
    val isVideo = attachment.kind == AttachmentKind.Video
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        if (!isVideo) {
            AsyncImage(
                model = MediaSource.Local(attachment.file.uri),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isVideo) {
            if (poster != null) VideoFrame(frame = poster, modifier = Modifier.fillMaxSize())
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = VIDEO_SHADE_ALPHA)))
            Icon(
                painter = painterResource(MetoIcons.PlayArrow),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(VideoGlyphSize),
            )
        }
    }
}

/** One frame of a staged video, cover-cropped into [modifier]'s bounds. */
@Composable
internal fun VideoFrame(frame: VideoFrameUi, modifier: Modifier = Modifier) {
    AsyncImage(
        model = frame.jpeg,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

private val VideoGlyphSize = 20.dp
private const val VIDEO_SHADE_ALPHA = 0.25f
