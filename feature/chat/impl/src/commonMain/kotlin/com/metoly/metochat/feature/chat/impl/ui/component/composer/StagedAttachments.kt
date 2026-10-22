@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_attachment_open
import com.metoly.metochat.feature.chat.impl.resources.chat_attachment_remove
import com.metoly.metochat.feature.chat.impl.resources.chat_attachment_video_duration
import com.metoly.metochat.feature.chat.impl.ui.attachment.editor.VideoFrame
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val TileSize = 72.dp
private val RemoveButtonSize = 28.dp
private val RemoveIconSize = 16.dp
private val VideoGlyphSize = 24.dp
private const val REMOVE_BACKGROUND_ALPHA = 0.6f
private const val VIDEO_SHADE_ALPHA = 0.25f
private const val BADGE_BACKGROUND_ALPHA = 0.6f

/**
 * Picked files above the composer, each with a button that removes it. A photo or video opens
 * the media editor when tapped ([onOpen]), where it is seen large, edited and captioned. A video
 * shows the frame its sent part starts at and how long that part is ([videoPreviews], ADR 0028).
 */
@Composable
internal fun StagedAttachments(
    attachments: ImmutableList<StagedAttachmentUi>,
    videoPreviews: ImmutableList<VideoPreviewUi>,
    onRemove: (key: String) -> Unit,
    onOpen: (key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = MetoSpacing.md),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        items(items = attachments, key = { it.key }) { attachment ->
            AttachmentTile(
                attachment = attachment,
                preview = videoPreviews.firstOrNull { it.key == attachment.key },
                onRemove = { onRemove(attachment.key) },
                onOpen = { onOpen(attachment.key) }.takeIf { attachment.isMedia },
                modifier = Modifier.animateItem(),
            )
        }
    }
}

@Composable
private fun AttachmentTile(
    attachment: StagedAttachmentUi,
    preview: VideoPreviewUi?,
    onRemove: () -> Unit,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val openLabel = stringResource(Res.string.chat_attachment_open)
    Box(
        modifier = modifier
            .size(TileSize)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = openLabel, onClick = onOpen) else Modifier),
    ) {
        when (attachment.kind) {
            AttachmentKind.Image -> AsyncImage(
                model = MediaSource.Local(attachment.file.uri),
                contentDescription = attachment.file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            AttachmentKind.Video -> VideoTile(attachment = attachment, preview = preview)
            AttachmentKind.Audio -> FileTile(icon = MetoIcons.Audiotrack, name = attachment.file.name)
            AttachmentKind.Document -> FileTile(icon = MetoIcons.Description, name = attachment.file.name)
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(RemoveButtonSize)
                .padding(MetoSpacing.xxs)
                .background(Color.Black.copy(alpha = REMOVE_BACKGROUND_ALPHA), CircleShape),
        ) {
            Icon(
                painter = painterResource(MetoIcons.Close),
                contentDescription = stringResource(Res.string.chat_attachment_remove),
                tint = Color.White,
                modifier = Modifier.size(RemoveIconSize),
            )
        }
    }
}

/**
 * A video: the frame its sent part starts at under the play glyph and the length of that part,
 * or the video glyph, its name and how large it is until it has been read (or where videos are
 * not read at all — a device without a video toolkit, ADR 0044, where the size is the only thing
 * that can be said about what will be sent).
 */
@Composable
private fun VideoTile(attachment: StagedAttachmentUi, preview: VideoPreviewUi?) {
    val edits = attachment.videoEdits
    val poster = preview?.frameAt(edits?.trimStartMillis ?: 0L)
    if (poster == null) {
        FileTile(
            icon = MetoIcons.Videocam,
            name = attachment.file.name,
            detail = MediaFormatter.fileSize(attachment.file.sizeBytes),
        )
        return
    }
    Box(modifier = Modifier.fillMaxSize()) {
        VideoFrame(frame = poster, modifier = Modifier.fillMaxSize())
        Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = VIDEO_SHADE_ALPHA)))
        Icon(
            painter = painterResource(MetoIcons.PlayArrow),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.align(Alignment.Center).size(VideoGlyphSize),
        )
        preview.durationMillis?.let { duration ->
            val kept = MediaFormatter.duration(edits?.keptDurationMillis(duration) ?: duration)
            val label = stringResource(Res.string.chat_attachment_video_duration, kept)
            Text(
                text = kept,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(MetoSpacing.xs)
                    .background(Color.Black.copy(alpha = BADGE_BACKGROUND_ALPHA), MaterialTheme.shapes.extraSmall)
                    .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs)
                    .semantics { contentDescription = label },
            )
        }
    }
}

@Composable
private fun FileTile(icon: DrawableResource, name: String, detail: String? = null) {
    Column(
        modifier = Modifier.fillMaxSize().padding(MetoSpacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painter = painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        detail?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
