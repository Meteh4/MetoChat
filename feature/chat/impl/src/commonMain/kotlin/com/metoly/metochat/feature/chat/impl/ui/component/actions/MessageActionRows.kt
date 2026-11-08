@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy_link
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_open_in_viewer
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_react_offline_reason
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_reply
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_star
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_unstar
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Pure UI state for the Edit row in [MessageActionsMenu], disabling edits offline (`R-OFF-10`). */
@Immutable
internal data class EditActionRowState(
    val enabled: Boolean,
    val supportingTextRes: StringResource?,
)

/** Pure UI state for the reaction bar and emoji picker when connectivity changes (`R-OFF-10`). */
@Immutable
internal data class ReactionBarState(
    val enabled: Boolean,
    val supportingTextRes: StringResource?,
)

internal fun resolveEditActionRowState(isOffline: Boolean): EditActionRowState = EditActionRowState(
    enabled = !isOffline,
    supportingTextRes = if (isOffline) Res.string.chat_actions_edit_offline_reason else null,
)

internal fun resolveReactionBarState(isOffline: Boolean): ReactionBarState = ReactionBarState(
    enabled = !isOffline,
    supportingTextRes = if (isOffline) Res.string.chat_actions_react_offline_reason else null,
)

/** The action rows of one message, shown under the reactions in [MessageActionsMenu]. */
@Composable
internal fun MessageActionRowsColumn(
    actions: MessageActionsUi,
    isOffline: Boolean,
    onSelectAction: (ChatAction) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenInViewer: () -> Unit,
) {
    val messageId = actions.messageId
    Column(modifier = Modifier.fillMaxWidth()) {
        if (actions.canReply) {
            MessageActionRow(MetoIcons.Reply, Res.string.chat_actions_reply) {
                onSelectAction(ChatAction.StartReply(actions.key))
            }
        }
        if (actions.canForward && messageId != null) {
            MessageActionRow(MetoIcons.Forward, Res.string.chat_actions_forward) {
                onSelectAction(ChatAction.RequestForward(actions.key))
            }
        }
        actions.copyText?.let { text ->
            MessageActionRow(MetoIcons.ContentCopy, Res.string.chat_actions_copy) { onCopyText(text) }
        }
        actions.primaryLinkUrl?.let { linkUrl ->
            MessageActionRow(MetoIcons.Link, Res.string.chat_actions_copy_link) { onCopyText(linkUrl) }
        }
        if (messageId != null) {
            MessageActionRow(
                icon = MetoIcons.Star,
                label = if (actions.isStarred) Res.string.chat_actions_unstar else Res.string.chat_actions_star,
            ) {
                onSelectAction(ChatAction.ToggleStar(messageId, starred = !actions.isStarred))
            }
        }
        if (actions.canEdit && messageId != null) {
            val editState = resolveEditActionRowState(isOffline)
            MessageActionRow(
                icon = MetoIcons.Edit,
                label = Res.string.chat_actions_edit,
                enabled = editState.enabled,
                supportingText = editState.supportingTextRes,
            ) {
                onSelectAction(ChatAction.StartEdit(messageId))
            }
        }
        if (actions.canOpenInViewer) {
            MessageActionRow(MetoIcons.OpenInNew, Res.string.chat_actions_open_in_viewer, onClick = onOpenInViewer)
        }
        if (actions.canDelete) {
            MessageActionRow(MetoIcons.Delete, Res.string.chat_actions_delete, color = MaterialTheme.colorScheme.error) {
                onSelectAction(ChatAction.RequestMessageDeletion(actions.key))
            }
        }
    }
}

@Composable
private fun MessageActionRow(
    icon: DrawableResource,
    label: StringResource,
    color: Color = Color.Unspecified,
    enabled: Boolean = true,
    supportingText: StringResource? = null,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(label), color = color) },
        supportingContent = if (supportingText != null) {
            {
                Text(
                    text = stringResource(supportingText),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        leadingContent = {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else color,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .graphicsLayer { alpha = if (enabled) 1f else DISABLED_ALPHA }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    )
}

private const val DISABLED_ALPHA = 0.38f
