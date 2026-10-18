@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_last_message_mine_prefix
import com.metoly.metochat.feature.conversations.impl.resources.conversations_muted
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_audio
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_deleted
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_document
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_group_activity
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_location
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_photo
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_photos
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_poll
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_sticker
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_unsupported
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_video
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_video_duration
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_voice
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_voice_duration
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import com.metoly.metochat.feature.conversations.impl.ui.model.LastMessageUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A chat list row: the peer, the newest message ("You: …" for own ones), its time and the unread
 * count. Unread conversations are emphasized. A long press (with haptics) asks to delete it.
 */
@Composable
internal fun ConversationListItem(
    conversation: ConversationItemUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isUnread = conversation.unreadBadge != null
    val lastMessage = conversation.lastMessage
    // Explicit types: lambdas are only inferred as @Composable where that type is expected.
    val supportingContent: (@Composable () -> Unit)? = if (lastMessage == null) {
        null
    } else {
        { LastMessageText(message = lastMessage, isMine = conversation.isLastMessageMine, isUnread = isUnread) }
    }
    val trailingContent: (@Composable RowScope.() -> Unit)? = if (conversation.timestamp == null && !isUnread) {
        null
    } else {
        { ActivityInfo(conversation = conversation, isUnread = isUnread) }
    }

    val longClickLabel = stringResource(Res.string.conversations_delete_chat)
    Surface(
        modifier = modifier
            .clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClickLabel = longClickLabel, onLongClick = onLongClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = conversation.nickname,
            fullName = conversation.fullName,
            avatarUrl = conversation.avatarUrl,
            isOnline = conversation.isOnline,
            supportingContent = supportingContent,
            trailingContent = trailingContent,
        )
    }
}

/** Time of the newest activity above the unread badge. */
@Composable
private fun ActivityInfo(conversation: ConversationItemUi, isUnread: Boolean) {
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            conversation.timestamp?.let { timestamp ->
                Text(
                    text = timestamp.asString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (conversation.isMuted) {
                Icon(
                    painter = painterResource(MetoIcons.NotificationsOff),
                    contentDescription = stringResource(Res.string.conversations_muted),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MutedIconSize),
                )
            }
        }
        conversation.unreadBadge?.let { badge ->
            Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(badge) }
        }
    }
}

/** The newest message on one line, with an icon for media ("📷 Photo", "🎤 Voice message (0:07)"). */
@Composable
private fun LastMessageText(message: LastMessageUi, isMine: Boolean, isUnread: Boolean) {
    val color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val label = lastMessageLabel(message)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        if (isMine) {
            Text(
                text = stringResource(Res.string.conversations_last_message_mine_prefix),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isUnread) FontWeight.SemiBold else null,
                color = color,
                maxLines = 1,
            )
        }
        message.kind.icon()?.let { icon ->
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(PreviewIconSize),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (isUnread) FontWeight.SemiBold else null,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The text of the message, or a label of what it is when it has none. */
@Composable
private fun lastMessageLabel(message: LastMessageUi): String {
    if (
        message.text.isNotEmpty() &&
        message.kind != MessageKind.Audio &&
        message.kind != MessageKind.Deleted &&
        message.kind != MessageKind.System
    ) {
        return message.text
    }
    val detail = message.detail
    return when (message.kind) {
        MessageKind.Text -> message.text
        MessageKind.Image -> stringResource(Res.string.conversations_preview_photo)
        MessageKind.MultiImage ->
            pluralStringResource(Res.plurals.conversations_preview_photos, message.attachmentCount, message.attachmentCount)
        MessageKind.Video -> if (detail != null) {
            stringResource(Res.string.conversations_preview_video_duration, detail)
        } else {
            stringResource(Res.string.conversations_preview_video)
        }
        MessageKind.Audio -> if (detail != null) {
            stringResource(Res.string.conversations_preview_voice_duration, detail)
        } else {
            stringResource(Res.string.conversations_preview_voice)
        }
        MessageKind.AudioFile -> detail ?: stringResource(Res.string.conversations_preview_audio)
        MessageKind.Document -> detail ?: stringResource(Res.string.conversations_preview_document)
        MessageKind.Location -> stringResource(Res.string.conversations_preview_location)
        MessageKind.Sticker -> stringResource(Res.string.conversations_preview_sticker)
        MessageKind.Poll -> stringResource(Res.string.conversations_preview_poll)
        MessageKind.System -> stringResource(Res.string.conversations_preview_group_activity)
        MessageKind.Unsupported -> stringResource(Res.string.conversations_preview_unsupported)
        MessageKind.Deleted -> stringResource(Res.string.conversations_preview_deleted)
    }
}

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
    MessageKind.Text, MessageKind.Unsupported -> null
}

private val PreviewIconSize = 16.dp
private val MutedIconSize = 14.dp
