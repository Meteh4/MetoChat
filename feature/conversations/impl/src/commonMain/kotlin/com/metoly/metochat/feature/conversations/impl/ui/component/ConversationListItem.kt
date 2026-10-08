package com.metoly.metochat.feature.conversations.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.conversations.impl.resources.Res
import com.metoly.metochat.feature.conversations.impl.resources.conversations_last_message_mine
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi
import org.jetbrains.compose.resources.stringResource

/**
 * A chat list row: the peer, the newest message ("You: …" for own ones), its time and the unread
 * count. Unread conversations are emphasized.
 */
@Composable
internal fun ConversationListItem(
    conversation: ConversationItemUi,
    onClick: () -> Unit,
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

    Surface(
        onClick = onClick,
        modifier = modifier,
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
        conversation.timestamp?.let { timestamp ->
            Text(
                text = timestamp.asString(),
                style = MaterialTheme.typography.labelSmall,
                color = if (isUnread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        conversation.unreadBadge?.let { badge ->
            Badge(containerColor = MaterialTheme.colorScheme.primary) { Text(badge) }
        }
    }
}

@Composable
private fun LastMessageText(message: String, isMine: Boolean, isUnread: Boolean) {
    Text(
        text = if (isMine) stringResource(Res.string.conversations_last_message_mine, message) else message,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (isUnread) FontWeight.SemiBold else null,
        color = if (isUnread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
