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
import com.metoly.metochat.core.model.media.DeviceMediaThumbnail
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.ui.media.MediaContentUi
import com.metoly.metochat.feature.chat.impl.ui.media.VideoPage
import com.metoly.metochat.feature.chat.impl.ui.media.ZoomablePhoto
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import org.jetbrains.compose.resources.painterResource

/**
 * One page of the media editor's pager: the photo as it will be sent (edits rendered), zoomable
 * like the media viewer's, or the video playing while it is the settled page. Both come from
 * the media viewer, so what is about to be sent looks like what was sent.
 */
@Composable
internal fun MediaEditorPage(
    attachment: StagedAttachmentUi,
    isCurrent: () -> Boolean,
    onVideoActiveChange: (player: VideoPlayerState, isActive: Boolean) -> Unit,
) {
    val uri = attachment.file.uri
    when (attachment.kind) {
        AttachmentKind.Video -> VideoPage(
            video = remember(uri) { MediaContentUi.Video(thumbnail = null, playableUri = uri) },
            isCurrent = isCurrent,
            quarterTurns = 0,
            onTap = {},
            onNeedPlayableUri = {},
            onActiveChange = onVideoActiveChange,
        )
        else -> ZoomablePhoto(
            photo = remember(uri) { MediaContentUi.Photo(MediaSource.Local(uri), width = null, height = null) },
            quarterTurns = 0,
            onTap = {},
        )
    }
}

/**
 * A staged photo or video as a small cover-cropped tile. A video picked from the recent strip
 * has the library's thumbnail; one from the file picker shows the video glyph on a dark tile,
 * as frames are not decoded for thumbnails.
 */
@Composable
internal fun MediaThumbnail(attachment: StagedAttachmentUi, modifier: Modifier = Modifier) {
    val isVideo = attachment.kind == AttachmentKind.Video
    val model: Any? = when {
        !isVideo -> MediaSource.Local(attachment.file.uri)
        attachment.libraryId != null -> DeviceMediaThumbnail(attachment.libraryId)
        else -> null
    }
    Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isVideo) {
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

private val VideoGlyphSize = 20.dp
private const val VIDEO_SHADE_ALPHA = 0.25f
