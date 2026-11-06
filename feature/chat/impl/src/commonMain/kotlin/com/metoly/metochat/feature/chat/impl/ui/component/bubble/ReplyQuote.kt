@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import com.metoly.metochat.feature.chat.impl.ui.image.pixels
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_audio
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_deleted
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_document
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_location
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_sticker
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_unsupported
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_video
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_voice
import com.metoly.metochat.feature.chat.impl.resources.chat_reply_you
import com.metoly.metochat.feature.chat.impl.ui.model.ReplyUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val AccentWidth = MetoSpacing.xxs
private val ThumbnailSize = MetoSpacing.touchTarget
private val KindIconSize = MetoSpacing.lg

/**
 * The quoted message: who wrote it, its text (or what it is: "Photo", "Voice message 0:12"…) and
 * a thumbnail for photos and videos, behind an [accent] bar. Used above a reply in a bubble
 * ([onClick] jumps to the original) and above the composer while replying or editing.
 *
 * @param title replaces the sender line (e.g. "Edit message" in the composer).
 */
@Composable
internal fun ReplyQuote(
    reply: ReplyUi,
    peerName: String,
    accent: Color,
    container: Color,
    modifier: Modifier = Modifier,
    title: String? = null,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .background(container)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .height(IntrinsicSize.Min),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.width(AccentWidth).fillMaxHeight().background(accent))
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xs),
        ) {
            Text(
                text = title ?: when {
                    reply.isFromMe -> stringResource(Res.string.chat_reply_you)
                    else -> reply.senderName ?: peerName
                },
                style = MaterialTheme.typography.labelLarge,
                color = accent,
                maxLines = if (title != null) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            ReplySummary(reply)
        }
        reply.thumbnail?.let { thumbnail ->
            // A quote's thumbnail is a few dozen dp: decode it at that, not at the photo's own size.
            BoxWithConstraints(modifier = Modifier.size(ThumbnailSize)) {
                AsyncImage(
                    model = rememberThumbnail(thumbnail, maxWidth.pixels(), maxHeight.pixels()),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun ReplySummary(reply: ReplyUi) {
    val kindLabel = reply.kind.label()
    val icon = reply.kind.icon()
    val text = when {
        reply.kind == MessageKind.Deleted -> kindLabel
        reply.text.isNotEmpty() -> reply.text
        // A file name says more than the kind.
        (reply.kind == MessageKind.Document || reply.kind == MessageKind.AudioFile) && reply.detail != null -> reply.detail
        reply.detail != null -> "$kindLabel ${reply.detail}"
        else -> kindLabel
    }
    Row(horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(KindIconSize),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontStyle = if (reply.kind == MessageKind.Deleted) FontStyle.Italic else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MessageKind.label(): String = stringResource(
    when (this) {
        MessageKind.Text -> Res.string.chat_reply_unsupported
        MessageKind.Image, MessageKind.MultiImage -> Res.string.chat_reply_photo
        MessageKind.Video -> Res.string.chat_reply_video
        MessageKind.Audio -> Res.string.chat_reply_voice
        MessageKind.AudioFile -> Res.string.chat_reply_audio
        MessageKind.Document -> Res.string.chat_reply_document
        MessageKind.Location -> Res.string.chat_reply_location
        MessageKind.Sticker -> Res.string.chat_reply_sticker
        MessageKind.Poll -> Res.string.chat_reply_poll
        MessageKind.System -> Res.string.chat_reply_unsupported
        MessageKind.Deleted -> Res.string.chat_reply_deleted
        MessageKind.Unsupported, MessageKind.Encrypted -> Res.string.chat_reply_unsupported
    },
)

private fun MessageKind.icon(): DrawableResource? = when (this) {
    MessageKind.Image, MessageKind.MultiImage -> MetoIcons.Image
    MessageKind.Video -> MetoIcons.Videocam
    MessageKind.Audio -> MetoIcons.Mic
    MessageKind.AudioFile -> MetoIcons.Audiotrack
    MessageKind.Document -> MetoIcons.Description
    MessageKind.Location -> MetoIcons.LocationOn
    MessageKind.Sticker -> MetoIcons.Image
    MessageKind.Poll -> MetoIcons.CheckCircle
    MessageKind.System -> null
    MessageKind.Deleted -> MetoIcons.Block
    MessageKind.Text, MessageKind.Unsupported, MessageKind.Encrypted -> null
}
