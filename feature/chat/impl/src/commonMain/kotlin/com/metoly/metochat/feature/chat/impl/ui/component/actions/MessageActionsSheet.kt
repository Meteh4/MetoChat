@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.ui.clipboard.plainTextClipEntry
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Contextual message menu with one-tap quick reactions, an inline searchable custom emoji picker,
 * and standard message actions (`R-NAV-16`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheet(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    onCopied: () -> Unit,
    onOpenInViewer: (clientId: String) -> Unit,
    isOffline: Boolean = false,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    var isPickerExpanded by rememberSaveable(actions.key) { mutableStateOf(false) }

    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = isPickerExpanded,
        onBackCompleted = {
            dismissKeyboard()
            isPickerExpanded = false
        },
    )

    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ChatAction.DismissMessageActions) },
        sheetState = sheetState,
    ) {
        MessageActionsSheetContent(
            actions = actions,
            isPickerExpanded = isPickerExpanded,
            onTogglePicker = { isPickerExpanded = !isPickerExpanded },
            onAction = onAction,
            onCopied = onCopied,
            onOpenInViewer = onOpenInViewer,
            isOffline = isOffline,
            sheetState = sheetState,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageActionsSheetContent(
    actions: MessageActionsUi,
    isPickerExpanded: Boolean,
    onTogglePicker: () -> Unit,
    onAction: (ChatAction) -> Unit,
    onCopied: () -> Unit,
    onOpenInViewer: (clientId: String) -> Unit,
    isOffline: Boolean = false,
    searchField: TextFieldState = rememberTextFieldState(),
    animateEntrance: Boolean = true,
    sheetState: SheetState? = null,
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val haptics = rememberMetoHaptics()
    val hasActed = remember(actions.key) { booleanArrayOf(false) }
    val closeThen: (ChatAction) -> Unit = { action ->
        if (!hasActed[0]) {
            hasActed[0] = sheetState != null
            if (sheetState != null) {
                scope.launch { sheetState.hide() }.invokeOnCompletion { onAction(action) }
            } else {
                onAction(action)
            }
        }
    }

    val messageId = actions.messageId
    val canReact = actions.reactions.isNotEmpty() && messageId != null
    val reactionBar = resolveReactionBarState(isOffline)
    val canonicalSelected = remember(actions.selectedReaction) {
        actions.selectedReaction?.let(MessageActionPolicy::canonicalizeReactionEmoji)
    }

    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = MetoSpacing.md)) {
        if (canReact) {
            QuickReactionBar(
                reactions = actions.reactions,
                selected = canonicalSelected,
                isExpanded = isPickerExpanded,
                enabled = reactionBar.enabled,
                animateEntrance = animateEntrance,
                onSelect = { emoji ->
                    if (!hasActed[0]) haptics.toggled(isOn = emoji != canonicalSelected)
                    closeThen(ChatAction.ToggleReaction(messageId, emoji))
                },
                onToggleMore = {
                    haptics.selectionChanged()
                    onTogglePicker()
                },
            )
            reactionBar.supportingTextRes?.let { reasonRes ->
                Text(
                    text = stringResource(reasonRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = MetoSpacing.lg)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = MetoSpacing.xs))
        }
        MessageActionsBody(
            actions = actions,
            showPicker = canReact && isPickerExpanded,
            canonicalSelected = canonicalSelected,
            reactionEnabled = reactionBar.enabled,
            isOffline = isOffline,
            searchField = searchField,
            onSelectEmoji = { emoji ->
                if (messageId != null) {
                    if (!hasActed[0]) haptics.toggled(isOn = emoji != canonicalSelected)
                    closeThen(ChatAction.ToggleReaction(messageId, emoji))
                }
            },
            onSelectAction = closeThen,
            onCopyText = { text ->
                if (!hasActed[0]) {
                    hasActed[0] = sheetState != null
                    scope.launch {
                        clipboard.setClipEntry(plainTextClipEntry(text))
                        sheetState?.hide()
                    }.invokeOnCompletion {
                        onAction(ChatAction.DismissMessageActions)
                        onCopied()
                    }
                }
            },
            onOpenInViewer = {
                scope.launch { sheetState?.hide() }.invokeOnCompletion {
                    onAction(ChatAction.DismissMessageActions)
                    onOpenInViewer(actions.clientId)
                }
            },
        )
    }
}

@Composable
private fun MessageActionsBody(
    actions: MessageActionsUi,
    showPicker: Boolean,
    canonicalSelected: String?,
    reactionEnabled: Boolean,
    isOffline: Boolean,
    searchField: TextFieldState,
    onSelectEmoji: (String) -> Unit,
    onSelectAction: (ChatAction) -> Unit,
    onCopyText: (String) -> Unit,
    onOpenInViewer: () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = showPicker,
        transitionSpec = { fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) },
        label = "messageActionsBody",
    ) { expanded ->
        if (expanded) {
            ReactionEmojiPicker(
                recentReactions = actions.recentReactions,
                selectedReaction = canonicalSelected,
                enabled = reactionEnabled,
                searchField = searchField,
                onSelectEmoji = onSelectEmoji,
            )
        } else {
            MessageActionRowsColumn(
                actions = actions,
                isOffline = isOffline,
                onSelectAction = onSelectAction,
                onCopyText = onCopyText,
                onOpenInViewer = onOpenInViewer,
            )
        }
    }
}

@Composable
private fun QuickReactionBar(
    reactions: ImmutableList<String>,
    selected: String?,
    isExpanded: Boolean,
    enabled: Boolean,
    animateEntrance: Boolean,
    onSelect: (String) -> Unit,
    onToggleMore: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        reactions.forEachIndexed { index, emoji ->
            ReactionEmojiCell(
                emoji = emoji,
                isSelected = emoji == selected,
                enabled = enabled,
                showRestContainer = true,
                entranceIndex = index.takeIf { animateEntrance },
                onClick = { onSelect(emoji) },
            )
        }
        MoreReactionsToggleButton(
            isExpanded = isExpanded,
            enabled = enabled,
            entranceIndex = reactions.size.takeIf { animateEntrance },
            onToggle = onToggleMore,
        )
    }
}
