@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The full emoji picker of one message, opened by "More reactions" (`+`) in
 * [MessageActionsMenu]. Search and categories need a field, so they are shown in a sheet rather
 * than in the menu's own window, where the keyboard would cover the field.
 *
 * Choosing an emoji closes the sheet first, then reacts (the reaction flies from the cell on
 * screen, R-MOT-9); dismissing it leaves the selection the long press started untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReactionPickerSheet(
    actions: MessageActionsUi,
    onAction: (ChatAction) -> Unit,
    isOffline: Boolean = false,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val haptics = rememberMetoHaptics()
    val reactionBar = resolveReactionBarState(isOffline)
    // One decision per opening: a second tap while the sheet is closing reacts again otherwise.
    val hasActed = remember(actions.key) { booleanArrayOf(false) }
    val selected = remember(actions.selectedReaction) {
        actions.selectedReaction?.let(MessageActionPolicy::canonicalizeReactionEmoji)
    }
    val messageId = actions.messageId

    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ChatAction.DismissMessageActions) },
        sheetState = sheetState,
    ) {
        Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = MetoSpacing.md)) {
            ReactionEmojiPicker(
                recentReactions = actions.recentReactions,
                selectedReaction = selected,
                enabled = reactionBar.enabled,
                onSelectEmoji = { emoji ->
                    if (messageId != null && !hasActed[0]) {
                        hasActed[0] = true
                        haptics.toggled(isOn = emoji != selected)
                        scope.launch { sheetState.hide() }.invokeOnCompletion {
                            onAction(ChatAction.ToggleReaction(messageId, emoji))
                        }
                    }
                },
            )
            reactionBar.supportingTextRes?.let { reasonRes ->
                Text(
                    text = stringResource(reasonRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = MetoSpacing.lg)
                        .padding(top = MetoSpacing.xs)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}
