@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val PreviewDefaultActions = MessageActionsUi(
    key = "peer:c1",
    messageId = "m1",
    clientId = "c1",
    reactions = MessageActionPolicy.QUICK_REACTIONS.toImmutableList(),
    recentReactions = persistentListOf("🔥", "🎉", "🚀", "🫶", "💯", "🇹🇷"),
    selectedReaction = "❤️",
    canReply = true,
    canForward = true,
    copyText = "Ship the custom emoji reaction picker today!",
    canDelete = true,
)

private val PreviewCustomReactionActions = MessageActionsUi(
    key = "me:c2",
    messageId = "m2",
    clientId = "c2",
    reactions = MessageActionPolicy.quickReactionsFor("🔥").toImmutableList(),
    recentReactions = persistentListOf("🔥", "🎉", "🚀", "🫶", "💯", "🇹🇷"),
    selectedReaction = "🔥",
    canReply = true,
    canForward = true,
    canEdit = true,
    copyText = "Custom fire reaction stays surfaced right on the quick strip.",
    canDelete = true,
    isStarred = true,
)

@Preview(name = "Actions sheet — Collapsed Light")
@Composable
private fun MessageActionsCollapsedLightPreview() {
    SheetPreviewHost(actions = PreviewDefaultActions, isExpanded = false, darkTheme = false)
}

@Preview(name = "Actions sheet — Custom selected & Offline Dark")
@Composable
private fun MessageActionsCustomOfflineDarkPreview() {
    SheetPreviewHost(
        actions = PreviewCustomReactionActions,
        isExpanded = false,
        darkTheme = true,
        isOffline = true,
    )
}

@Preview(name = "Actions sheet — Expanded Picker Light")
@Composable
private fun MessageActionsExpandedLightPreview() {
    SheetPreviewHost(actions = PreviewCustomReactionActions, isExpanded = true, darkTheme = false)
}

@Preview(name = "Actions sheet — Expanded Picker Dark")
@Composable
private fun MessageActionsExpandedDarkPreview() {
    SheetPreviewHost(actions = PreviewCustomReactionActions, isExpanded = true, darkTheme = true)
}

@Preview(name = "Actions sheet — Search Results Dark")
@Composable
private fun MessageActionsSearchDarkPreview() {
    SheetPreviewHost(
        actions = PreviewDefaultActions,
        isExpanded = true,
        darkTheme = true,
        initialQuery = "party",
    )
}

@Preview(name = "Actions sheet — Empty Search Light")
@Composable
private fun MessageActionsEmptySearchLightPreview() {
    SheetPreviewHost(
        actions = PreviewDefaultActions,
        isExpanded = true,
        darkTheme = false,
        initialQuery = "xyznonexistent",
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Preview(name = "Actions sheet — Interactive")
@Composable
private fun MessageActionsInteractivePreview() {
    var selected by remember { mutableStateOf<String?>("🔥") }
    var recents by remember { mutableStateOf<ImmutableList<String>>(persistentListOf("🔥", "🎉", "🚀")) }
    var expanded by remember { mutableStateOf(true) }

    MetoChatTheme(darkTheme = true) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            MessageActionsSheetContent(
                actions = PreviewDefaultActions.copy(
                    key = "interactive:${selected.orEmpty()}",
                    reactions = MessageActionPolicy.quickReactionsFor(selected).toImmutableList(),
                    recentReactions = recents,
                    selectedReaction = selected,
                ),
                isPickerExpanded = expanded,
                onTogglePicker = { expanded = !expanded },
                onAction = { action ->
                    if (action is ChatAction.ToggleReaction) {
                        val next = action.emoji.takeIf { it != selected }
                        selected = next
                        if (next != null) {
                            recents = MessageActionPolicy.recordRecentReaction(recents, next).toImmutableList()
                        }
                    }
                },
                onCopied = {},
                onOpenInViewer = {},
                animateEntrance = false,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SheetPreviewHost(
    actions: MessageActionsUi,
    isExpanded: Boolean,
    darkTheme: Boolean,
    isOffline: Boolean = false,
    initialQuery: String = "",
) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            MessageActionsSheetContent(
                actions = actions,
                isPickerExpanded = isExpanded,
                onTogglePicker = {},
                onAction = {},
                onCopied = {},
                onOpenInViewer = {},
                isOffline = isOffline,
                searchField = rememberTextFieldState(initialText = initialQuery),
                animateEntrance = false,
            )
        }
    }
}
