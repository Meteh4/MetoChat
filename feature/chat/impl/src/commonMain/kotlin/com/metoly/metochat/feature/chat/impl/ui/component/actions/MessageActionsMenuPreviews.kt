@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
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
    canOpenInViewer = true,
    canDelete = true,
    isStarred = true,
)

@Preview(name = "Message actions menu — Light")
@Composable
private fun MessageActionsMenuLightPreview() {
    MenuPreviewHost(actions = PreviewDefaultActions, darkTheme = false)
}

@Preview(name = "Message actions menu — Custom selected Dark")
@Composable
private fun MessageActionsMenuDarkPreview() {
    MenuPreviewHost(actions = PreviewCustomReactionActions, darkTheme = true)
}

@Preview(name = "Message actions menu — Offline Dark")
@Composable
private fun MessageActionsMenuOfflinePreview() {
    MenuPreviewHost(actions = PreviewCustomReactionActions, darkTheme = true, isOffline = true)
}

@Preview(name = "Message actions menu — Interactive")
@Composable
private fun MessageActionsMenuInteractivePreview() {
    var selected by remember { mutableStateOf<String?>("🔥") }
    var recents by remember { mutableStateOf<ImmutableList<String>>(persistentListOf("🔥", "🎉", "🚀")) }

    MetoChatTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            MenuCard {
                MessageActionsMenuBody(
                    actions = PreviewDefaultActions.copy(
                        reactions = MessageActionPolicy.quickReactionsFor(selected).toImmutableList(),
                        recentReactions = recents,
                        selectedReaction = selected,
                    ),
                    isOffline = false,
                    onReaction = { emoji ->
                        val next = emoji.takeIf { it != selected }
                        selected = next
                        if (next != null) {
                            recents = MessageActionPolicy.recordRecentReaction(recents, next).toImmutableList()
                        }
                    },
                    onOpenReactionPicker = {},
                    onSelectAction = {},
                    onCopyText = {},
                    onOpenInViewer = {},
                )
            }
        }
    }
}

@Preview(name = "Reaction picker — Light")
@Composable
private fun ReactionPickerLightPreview() {
    PickerPreviewHost(darkTheme = false, initialQuery = "")
}

@Preview(name = "Reaction picker — Search Dark")
@Composable
private fun ReactionPickerSearchPreview() {
    PickerPreviewHost(darkTheme = true, initialQuery = "party")
}

@Composable
private fun MenuPreviewHost(
    actions: MessageActionsUi,
    darkTheme: Boolean,
    isOffline: Boolean = false,
) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            MenuCard {
                MessageActionsMenuBody(
                    actions = actions,
                    isOffline = isOffline,
                    onReaction = {},
                    onOpenReactionPicker = {},
                    onSelectAction = {},
                    onCopyText = {},
                    onOpenInViewer = {},
                )
            }
        }
    }
}

/** The menu's card as `MetoAnchoredMenu` draws it: a glass body with the same vertical padding. */
@Composable
private fun MenuCard(content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(MetoSpacing.lg).width(PreviewMenuWidth)) {
        MetoGlassSurface(shape = MaterialTheme.shapes.extraLarge) {
            Column(modifier = Modifier.padding(vertical = MetoSpacing.xs)) {
                content()
            }
        }
    }
}

@Composable
private fun PickerPreviewHost(darkTheme: Boolean, initialQuery: String) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            ReactionEmojiPicker(
                recentReactions = PreviewDefaultActions.recentReactions,
                selectedReaction = PreviewDefaultActions.selectedReaction,
                onSelectEmoji = {},
                searchField = rememberTextFieldState(initialText = initialQuery),
            )
        }
    }
}

private val PreviewMenuWidth = 344.dp
