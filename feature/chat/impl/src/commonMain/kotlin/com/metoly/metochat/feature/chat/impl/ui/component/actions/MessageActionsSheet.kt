package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_remove_reaction
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_reply
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val EmojiButtonSize = 48.dp
private val EmojiSize = 24.sp

/**
 * What can be done with a long-pressed message: one-tap reactions on top, then Reply, Copy, Edit
 * and Delete, each only when [MessageActionsUi] offers it. The sheet slides away before the
 * chosen action runs, so the composer or a dialog appears after it, not under it.
 *
 * This is a contextual menu of the chat screen's state, not a destination (R-NAV-16).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheet(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    onCopied: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val closeThen = { action: ChatAction ->
        scope.launch { sheetState.hide() }.invokeOnCompletion { onAction(action) }
        Unit
    }

    ModalBottomSheet(
        onDismissRequest = { onAction(ChatAction.DismissMessageActions) },
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = MetoSpacing.md)) {
            val messageId = actions.messageId
            if (actions.reactions.isNotEmpty() && messageId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.sm),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    actions.reactions.forEach { emoji ->
                        EmojiButton(
                            emoji = emoji,
                            isSelected = emoji == actions.selectedReaction,
                            onClick = { closeThen(ChatAction.ToggleReaction(messageId, emoji)) },
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = MetoSpacing.xs))
            }
            if (actions.canReply) {
                ActionRow(MetoIcons.Reply, Res.string.chat_actions_reply) { closeThen(ChatAction.StartReply(actions.key)) }
            }
            actions.copyText?.let { text ->
                ActionRow(MetoIcons.ContentCopy, Res.string.chat_actions_copy) {
                    scope.launch {
                        clipboard.setClipEntry(plainTextClipEntry(text))
                        sheetState.hide()
                    }.invokeOnCompletion {
                        onAction(ChatAction.DismissMessageActions)
                        onCopied()
                    }
                }
            }
            if (actions.canEdit && messageId != null) {
                ActionRow(MetoIcons.Edit, Res.string.chat_actions_edit) { closeThen(ChatAction.StartEdit(messageId)) }
            }
            if (actions.canDelete) {
                ActionRow(MetoIcons.Delete, Res.string.chat_actions_delete, color = MaterialTheme.colorScheme.error) {
                    closeThen(ChatAction.RequestMessageDeletion(actions.key))
                }
            }
        }
    }
}

@Composable
private fun EmojiButton(emoji: String, isSelected: Boolean, onClick: () -> Unit) {
    val description = stringResource(if (isSelected) Res.string.chat_actions_remove_reaction else Res.string.chat_actions_react, emoji)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .size(EmojiButtonSize)
            .semantics {
                contentDescription = description
                selected = isSelected
            },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text = emoji, fontSize = EmojiSize)
        }
    }
}

@Composable
private fun ActionRow(icon: DrawableResource, label: StringResource, color: Color = Color.Unspecified, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(label), color = color) },
        leadingContent = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}
