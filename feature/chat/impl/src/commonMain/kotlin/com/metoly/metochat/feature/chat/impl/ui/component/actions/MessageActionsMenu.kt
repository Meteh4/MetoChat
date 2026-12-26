@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_copy_link
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_edit
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_forward
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_open_in_viewer
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_reply
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_star
import com.metoly.metochat.feature.chat.impl.resources.chat_actions_unstar
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The menu of one message, anchored to its bubble: the app's [MetoDropdownMenu] pills, with a
 * header pill of one-tap reactions ending in "More reactions" (`+`) and then one pill per action
 * (reply, forward, copy, copy link, star, edit, open in full screen, delete) — the WhatsApp
 * pattern, so a long press never takes the screen over.
 *
 * Everything here acts on the selected message only; a user who wants to act on several messages
 * taps outside the menu, which dismisses it while the selection the long press started stays, and
 * keeps selecting. The menu never touches that selection: R-NAV-16 keeps the open menu in the
 * screen's state, and the selection in the screen's own, so one can end without the other.
 *
 * The searchable picker does not live in the menu: a field would fight the keyboard in this
 * window, so `+` hands the message to [ReactionPickerSheet] (ADR 0005 §7).
 */
@Composable
internal fun MessageActionsMenu(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    onCopyText: (text: String) -> Unit,
    onOpenInViewer: (clientId: String) -> Unit,
    onOpenReactionPicker: (key: String) -> Unit,
    isOffline: Boolean = false,
) {
    val haptics = rememberMetoHaptics()
    val messageId = actions.messageId
    val canonicalSelected = remember(actions.selectedReaction) {
        actions.selectedReaction?.let(MessageActionPolicy::canonicalizeReactionEmoji)
    }
    val reactionBar = resolveReactionBarState(isOffline)
    val editState = resolveEditActionRowState(isOffline)
    val canReact = actions.reactions.isNotEmpty() && messageId != null
    val dismiss: () -> Unit = { onAction(ChatAction.DismissMessageActions) }

    val header: (@Composable () -> Unit)? = if (canReact) {
        {
            MenuReactionStrip(
                reactions = actions.reactions,
                selected = canonicalSelected,
                enabled = reactionBar.enabled,
                supportingTextRes = reactionBar.supportingTextRes,
                onSelect = { emoji ->
                    haptics.toggled(isOn = emoji != canonicalSelected)
                    if (messageId != null) onAction(ChatAction.ToggleReaction(messageId, emoji))
                },
                onOpenReactionPicker = {
                    haptics.selectionChanged()
                    onOpenReactionPicker(actions.key)
                },
            )
        }
    } else {
        null
    }

    MetoDropdownMenu(
        // The menu exists only while the screen's state says so (R-NAV-16): it opens at once and
        // leaves with that state.
        expanded = true,
        onDismissRequest = dismiss,
        maxWidth = MenuMaxWidth,
        header = header,
    ) {
        if (actions.canReply) {
            item(Res.string.chat_actions_reply, MetoIcons.Reply) {
                onAction(ChatAction.StartReply(actions.key))
            }
        }
        if (actions.canForward && messageId != null) {
            item(Res.string.chat_actions_forward, MetoIcons.Forward) {
                onAction(ChatAction.RequestForward(actions.key))
            }
        }
        actions.copyText?.let { text ->
            item(Res.string.chat_actions_copy, MetoIcons.ContentCopy) { onCopyText(text) }
        }
        actions.primaryLinkUrl?.let { linkUrl ->
            item(Res.string.chat_actions_copy_link, MetoIcons.Link) { onCopyText(linkUrl) }
        }
        if (messageId != null) {
            item(
                label = if (actions.isStarred) Res.string.chat_actions_unstar else Res.string.chat_actions_star,
                icon = MetoIcons.Star,
            ) {
                onAction(ChatAction.ToggleStar(messageId, starred = !actions.isStarred))
            }
        }
        if (actions.canEdit && messageId != null) {
            item(
                label = Res.string.chat_actions_edit,
                icon = MetoIcons.Edit,
                enabled = editState.enabled,
                supportingText = editState.supportingTextRes,
            ) {
                onAction(ChatAction.StartEdit(messageId))
            }
        }
        if (actions.canOpenInViewer) {
            item(Res.string.chat_actions_open_in_viewer, MetoIcons.OpenInNew) {
                onOpenInViewer(actions.clientId)
            }
        }
        if (actions.canDelete) {
            item(Res.string.chat_actions_delete, MetoIcons.Delete, isDestructive = true) {
                onAction(ChatAction.RequestMessageDeletion(actions.key))
            }
        }
    }
}

/**
 * The header pill: the quick reactions in one row with "More reactions" pinned at its end, so a
 * narrow window scrolls the emoji and never the button, and the offline reason under it when
 * reacting is not possible (`R-OFF-10`).
 */
@Composable
internal fun MenuReactionStrip(
    reactions: ImmutableList<String>,
    selected: String?,
    enabled: Boolean,
    supportingTextRes: StringResource?,
    onSelect: (String) -> Unit,
    onOpenReactionPicker: () -> Unit,
) {
    Column(modifier = Modifier.widthIn(min = ReactionStripMinWidth).fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = MetoSpacing.xxs, end = MetoSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(modifier = Modifier.weight(1f)) {
                items(
                    items = reactions,
                    key = { emoji -> emoji },
                    contentType = { REACTION_CONTENT_TYPE },
                ) { emoji ->
                    ReactionEmojiCell(
                        emoji = emoji,
                        isSelected = emoji == selected,
                        enabled = enabled,
                        showRestContainer = true,
                        onClick = { onSelect(emoji) },
                    )
                }
            }
            MoreReactionsToggleButton(
                isExpanded = false,
                enabled = enabled,
                onToggle = onOpenReactionPicker,
            )
        }
        supportingTextRes?.let { reasonRes ->
            Text(
                text = stringResource(reasonRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = MetoSpacing.lg)
                    .padding(bottom = MetoSpacing.sm)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** Six 48dp emoji targets plus the "more" button: the strip never shrinks below one full row. */
private val ReactionStripMinWidth = 336.dp

/** Wider than a label, so the header pill keeps all six reactions and the "+" on one row. */
private val MenuMaxWidth = 344.dp

private const val REACTION_CONTENT_TYPE = "reaction"
