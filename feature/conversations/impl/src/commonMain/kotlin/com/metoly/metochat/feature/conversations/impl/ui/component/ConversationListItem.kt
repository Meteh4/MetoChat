@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.conversations.impl.ui.component

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_archive_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_delete_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_last_message_mine_prefix
import com.metoly.metochat.feature.conversations.impl.resources.conversations_muted
import com.metoly.metochat.feature.conversations.impl.resources.conversations_pin
import com.metoly.metochat.feature.conversations.impl.resources.conversations_pinned
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_audio
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_deleted
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_document
import com.metoly.metochat.feature.conversations.impl.resources.conversations_preview_encrypted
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
import com.metoly.metochat.feature.conversations.impl.resources.conversations_row_actions
import com.metoly.metochat.feature.conversations.impl.resources.conversations_open_contact
import com.metoly.metochat.feature.conversations.impl.resources.conversations_unarchive_chat
import com.metoly.metochat.feature.conversations.impl.resources.conversations_unpin
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import com.metoly.metochat.feature.conversations.impl.ui.model.LastMessageUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * A chat list row: the peer, the newest message ("You: …" for own ones), its time, the pin and the
 * unread count. Unread conversations are emphasized. A long press (with haptics) opens the row's
 * menu — pin or unpin it, archive or unarchive it, or delete the chat (ADR 0032, ADR 0033).
 */
@Composable
internal fun ConversationListItem(
    conversation: ConversationItemUi,
    onClick: () -> Unit,
    onSetPinned: (pinned: Boolean) -> Unit,
    onSetArchived: (archived: Boolean) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onAvatarClick: (() -> Unit)? = null,
) {
    val isUnread = conversation.unreadBadge != null
    val lastMessage = conversation.lastMessage
    // Explicit types: lambdas are only inferred as @Composable where that type is expected.
    val supportingContent: (@Composable () -> Unit)? = if (lastMessage == null) {
        null
    } else {
        { LastMessageText(message = lastMessage, isMine = conversation.isLastMessageMine, isUnread = isUnread) }
    }
    val trailingContent: (@Composable RowScope.() -> Unit)? =
        if (conversation.timestamp == null && !isUnread && !conversation.isPinned) {
            null
        } else {
            { ActivityInfo(conversation = conversation, isUnread = isUnread) }
        }

    val avatarContent: (@Composable () -> Unit)? = if (!conversation.isGroup && onAvatarClick == null) {
        null
    } else {
        {
            MetoAvatar(
                imageUrl = if (conversation.isGroup) conversation.groupPhotoInline else conversation.avatarUrl,
                imageSource = if (conversation.isGroup && conversation.groupPhotoInline == null) {
                    conversation.groupPhotoPath?.let(MediaSource::Remote)
                } else null,
                userId = conversation.peerId,
                groupId = conversation.id.takeIf { conversation.isGroup },
                placeholderPainter = if (conversation.isGroup) painterResource(MetoIcons.Groups) else null,
                contentDescription = null,
                isOnline = if (conversation.isGroup) null else conversation.isOnline,
                modifier = if (onAvatarClick != null) Modifier.clickable(
                    onClickLabel = stringResource(Res.string.conversations_open_contact),
                    onClick = onAvatarClick,
                ) else Modifier,
            )
        }
    }

    // The menu is the row's own: it opens over the row that was pressed, and closes on its own.
    var isMenuOpen by remember(conversation.id) { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .combinedClickable(
                    onClick = onClick,
                    onLongClickLabel = stringResource(Res.string.conversations_row_actions),
                    onLongClick = { isMenuOpen = true },
                ),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceBright,
        ) {
            UserListItem(
                nickname = conversation.nickname,
                fullName = conversation.fullName,
                avatarUrl = conversation.avatarUrl,
                userId = conversation.peerId,
                isOnline = conversation.isOnline,
                supportingContent = supportingContent,
                trailingContent = trailingContent,
                avatar = avatarContent,
            )
        }
        MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            // The label stays a resource: the menu's content is not a composable scope.
            item(
                label = if (conversation.isPinned) Res.string.conversations_unpin else Res.string.conversations_pin,
                icon = MetoIcons.PushPin,
                onClick = { onSetPinned(!conversation.isPinned) },
            )
            item(
                label = if (conversation.isArchived) Res.string.conversations_unarchive_chat else Res.string.conversations_archive_chat,
                icon = MetoIcons.Archive,
                onClick = { onSetArchived(!conversation.isArchived) },
            )
            item(
                Res.string.conversations_delete_chat,
                icon = MetoIcons.Delete,
                isDestructive = true,
                onClick = onDelete,
            )
        }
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
            if (conversation.isPinned) {
                Icon(
                    painter = painterResource(MetoIcons.PushPin),
                    contentDescription = stringResource(Res.string.conversations_pinned),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MutedIconSize),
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
        // The server holds ciphertext and no body for these (ADR 0048 §2.6): the list names the
        // kind of message instead of showing an empty line.
        MessageKind.Encrypted -> stringResource(Res.string.conversations_preview_encrypted)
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
    MessageKind.Text, MessageKind.Unsupported, MessageKind.Encrypted -> null
}

private val PreviewIconSize = 16.dp
private val MutedIconSize = 14.dp
