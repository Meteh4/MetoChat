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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_attachment_open
import com.metoly.metochat.feature.chat.impl.resources.chat_attachment_remove
import com.metoly.metochat.feature.chat.impl.ui.model.AttachmentKind
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val TileSize = 72.dp
private val RemoveButtonSize = 28.dp
private val RemoveIconSize = 16.dp
private const val REMOVE_BACKGROUND_ALPHA = 0.6f

/**
 * Picked files above the composer, each with a button that removes it. A photo or video opens
 * the media editor when tapped ([onOpen]), where it is seen large, edited and captioned.
 */
@Composable
internal fun StagedAttachments(
    attachments: ImmutableList<StagedAttachmentUi>,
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
            AttachmentKind.Video -> FileTile(icon = MetoIcons.Videocam, name = attachment.file.name)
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

@Composable
private fun FileTile(icon: DrawableResource, name: String) {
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
    }
}
