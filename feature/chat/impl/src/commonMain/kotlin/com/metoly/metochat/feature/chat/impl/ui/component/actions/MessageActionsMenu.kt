@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.component.MetoAnchoredMenu
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The menu of one message, anchored to its bubble: a strip of one-tap reactions ending in "More
 * reactions" (`+`), and the actions of that single message (reply, forward, copy, star, edit, open
 * in full screen, delete) — the WhatsApp pattern, so a long press never takes the screen over.
 *
 * Everything here acts on the selected message only; a user who wants to act on several messages
 * taps outside the menu, which dismisses it while the selection the long press started stays, and
 * keeps selecting. Copying and "open in full screen" are finished by this component (the clipboard
 * and the viewer live in the UI), so they also close the menu themselves; every other action is
 * dispatched as a [ChatAction] and the screen's state closes the menu.
 *
 * The searchable picker does not live in the menu: a field would fight the keyboard in this
 * window, so `+` hands the message to [ReactionPickerSheet] (R-NAV-16, ADR 0005).
 */
@Composable
internal fun MessageActionsMenu(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    onCopied: () -> Unit,
    onOpenInViewer: (clientId: String) -> Unit,
    onOpenReactionPicker: (key: String) -> Unit,
    isOffline: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    val canonicalSelected = remember(actions.selectedReaction) {
        actions.selectedReaction?.let(MessageActionPolicy::canonicalizeReactionEmoji)
    }
    val dismiss: () -> Unit = { onAction(ChatAction.DismissMessageActions) }
    val messageId = actions.messageId

    MetoAnchoredMenu(onDismissRequest = dismiss) {
        MessageActionsMenuBody(
            actions = actions,
            isOffline = isOffline,
            onReaction = { emoji ->
                haptics.toggled(isOn = emoji != canonicalSelected)
                if (messageId != null) onAction(ChatAction.ToggleReaction(messageId, emoji))
            },
            onOpenReactionPicker = {
                haptics.selectionChanged()
                onOpenReactionPicker(actions.key)
            },
            onSelectAction = onAction,
            onCopyText = { text ->
                scope.launch {
                    clipboard.setClipEntry(plainTextClipEntry(text))
                    dismiss()
                    onCopied()
                }
            },
            onOpenInViewer = {
                onOpenInViewer(actions.clientId)
                dismiss()
            },
        )
    }
}

/** [MessageActionsMenu] without its window: the strip, the offline reason and the action rows. */
@Composable
internal fun MessageActionsMenuBody(
    actions: MessageActionsUi,
    isOffline: Boolean,
    onReaction: (String) -> Unit,
    onOpenReactionPicker: () -> Unit,
    onSelectAction: (ChatAction) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenInViewer: () -> Unit,
) {
    val reactionBar = resolveReactionBarState(isOffline)
    val canReact = actions.reactions.isNotEmpty() && actions.messageId != null
    val selected = remember(actions.selectedReaction) {
        actions.selectedReaction?.let(MessageActionPolicy::canonicalizeReactionEmoji)
    }
    if (canReact) {
        MenuReactionStrip(
            reactions = actions.reactions,
            selected = selected,
            enabled = reactionBar.enabled,
            onSelect = onReaction,
            onOpenReactionPicker = onOpenReactionPicker,
        )
        reactionBar.supportingTextRes?.let { reasonRes ->
            Text(
                text = stringResource(reasonRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xxs)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
        )
    }
    MessageActionRowsColumn(
        actions = actions,
        isOffline = isOffline,
        onSelectAction = onSelectAction,
        onCopyText = onCopyText,
        onOpenInViewer = onOpenInViewer,
    )
}

/**
 * The quick reactions in one row with "More reactions" pinned at its end: the strip stays inside
 * the card on a narrow window by scrolling the emoji, never the button, so the way to the full
 * picker is always on screen.
 */
@Composable
private fun MenuReactionStrip(
    reactions: ImmutableList<String>,
    selected: String?,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onOpenReactionPicker: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = MetoSpacing.xxs, end = MetoSpacing.xxs, top = MetoSpacing.xxs),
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
}

private const val REACTION_CONTENT_TYPE = "reaction"
