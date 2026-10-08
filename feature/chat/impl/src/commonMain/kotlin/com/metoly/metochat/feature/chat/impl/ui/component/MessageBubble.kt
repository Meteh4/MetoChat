package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_message_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_message_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_message_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_message_seen
import com.metoly.metochat.feature.chat.impl.resources.chat_message_sending
import com.metoly.metochat.feature.chat.impl.resources.chat_message_sent
import com.metoly.metochat.feature.chat.impl.ui.model.MessageItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private const val MAX_WIDTH_FRACTION = 0.8f
private const val SENDING_ALPHA = 0.7f
private val StatusIconSize = 14.dp
private val Round = 18.dp
private val Joined = 4.dp

private const val SECONDARY_TEXT_ALPHA = 0.7f

// On the sender's side the bottom corner is tight (the "tail", or the joint to the next bubble),
// and so is the top corner unless the bubble starts a group.
private val MineFirst = RoundedCornerShape(topStart = Round, topEnd = Round, bottomEnd = Joined, bottomStart = Round)
private val MineFollowing = RoundedCornerShape(topStart = Round, topEnd = Joined, bottomEnd = Joined, bottomStart = Round)
private val PeerFirst = RoundedCornerShape(topStart = Round, topEnd = Round, bottomEnd = Round, bottomStart = Joined)
private val PeerFollowing = RoundedCornerShape(topStart = Joined, topEnd = Round, bottomEnd = Round, bottomStart = Joined)

private fun bubbleShape(isMine: Boolean, isFirstInGroup: Boolean): RoundedCornerShape = when {
    isMine && isFirstInGroup -> MineFirst
    isMine -> MineFollowing
    isFirstInGroup -> PeerFirst
    else -> PeerFollowing
}

/**
 * A chat bubble: own messages on the end side in the primary color, the peer's on the start side.
 * Own messages show time and delivery state; a failed one opens Retry / Delete when tapped.
 */
@Composable
internal fun MessageBubble(
    message: MessageItemUi,
    onRetry: (clientId: String) -> Unit,
    onDelete: (clientId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isFailed = message.status == MessageStatusUi.Failed
    val container = if (message.isMine) colors.primary else colors.surfaceContainerHigh
    val content = if (message.isMine) colors.onPrimary else colors.onSurface
    var isMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = if (message.isFirstInGroup) MetoSpacing.sm else MetoSpacing.xxs),
        horizontalArrangement = if (message.isMine) Arrangement.End else Arrangement.Start,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(MAX_WIDTH_FRACTION),
            contentAlignment = if (message.isMine) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Column(horizontalAlignment = if (message.isMine) Alignment.End else Alignment.Start) {
                Surface(
                    onClick = { isMenuOpen = true },
                    enabled = isFailed,
                    shape = bubbleShape(message.isMine, message.isFirstInGroup),
                    color = if (message.status == MessageStatusUi.Sending) {
                        container.copy(alpha = SENDING_ALPHA)
                    } else {
                        container
                    },
                    contentColor = content,
                ) {
                    Column(modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm)) {
                        Text(text = message.text, style = MaterialTheme.typography.bodyLarge)
                        Row(
                            modifier = Modifier.align(Alignment.End),
                            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = message.time,
                                style = MaterialTheme.typography.labelSmall,
                                color = content.copy(alpha = SECONDARY_TEXT_ALPHA),
                            )
                            message.status?.let { status -> StatusIcon(status = status, tint = content) }
                        }
                    }
                }
                if (isFailed) {
                    Text(
                        text = stringResource(Res.string.chat_message_failed),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.error,
                        modifier = Modifier.padding(top = MetoSpacing.xxs, end = MetoSpacing.xs),
                    )
                }
                DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.chat_message_retry)) },
                        onClick = {
                            isMenuOpen = false
                            onRetry(message.clientId)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.chat_message_delete), color = colors.error) },
                        onClick = {
                            isMenuOpen = false
                            onDelete(message.clientId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(status: MessageStatusUi, tint: Color) {
    val (icon, description) = when (status) {
        MessageStatusUi.Sending -> MetoIcons.Schedule to Res.string.chat_message_sending
        MessageStatusUi.Sent -> MetoIcons.Check to Res.string.chat_message_sent
        MessageStatusUi.Seen -> MetoIcons.DoneAll to Res.string.chat_message_seen
        MessageStatusUi.Failed -> MetoIcons.Error to Res.string.chat_message_failed
    }
    Icon(
        painter = painterResource(icon),
        contentDescription = stringResource(description),
        tint = if (status == MessageStatusUi.Failed) MaterialTheme.colorScheme.error else tint,
        modifier = Modifier.size(StatusIconSize),
    )
}
