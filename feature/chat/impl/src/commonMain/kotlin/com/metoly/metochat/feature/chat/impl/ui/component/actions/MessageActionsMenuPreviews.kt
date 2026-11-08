@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import kotlinx.collections.immutable.toImmutableList

@Preview(name = "Message reactions — Light")
@Composable
private fun MessageReactionsStripLightPreview() {
    MessageReactionsStripPreview(darkTheme = false, isOffline = false)
}

@Preview(name = "Message reactions — Dark")
@Composable
private fun MessageReactionsStripDarkPreview() {
    MessageReactionsStripPreview(darkTheme = true, isOffline = false)
}

@Preview(name = "Message reactions — Offline")
@Composable
private fun MessageReactionsStripOfflinePreview() {
    MessageReactionsStripPreview(darkTheme = false, isOffline = true)
}

/**
 * The header the message menu puts over its pills: the messages' quick reactions, one already
 * chosen, the `+` for the searchable picker, and the reason it is inert when offline. The pills
 * below it are the design system's own preview; this is the part that belongs to chat.
 */
@Composable
private fun MessageReactionsStripPreview(darkTheme: Boolean, isOffline: Boolean) {
    val reactionBar = resolveReactionBarState(isOffline)
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(modifier = Modifier.padding(MetoSpacing.lg)) {
                MetoGlassSurface(shape = MaterialTheme.shapes.extraLarge) {
                    MenuReactionStrip(
                        reactions = MessageActionsMenuPreviewData.reactions,
                        selected = MessageActionsMenuPreviewData.reactions.first(),
                        enabled = reactionBar.enabled,
                        supportingTextRes = reactionBar.supportingTextRes,
                        onSelect = {},
                        onOpenReactionPicker = {},
                    )
                }
            }
        }
    }
}

/** The same quick reactions the menu offers, without a whole fake message. */
private object MessageActionsMenuPreviewData {
    val reactions = MessageActionPolicy.QUICK_REACTIONS.toImmutableList()
}

@Preview(name = "Message reactions — narrow window")
@Composable
private fun MessageReactionsStripNarrowPreview() {
    val reactionBar = resolveReactionBarState(isOffline = false)
    MetoChatTheme(darkTheme = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(modifier = Modifier.padding(MetoSpacing.lg).width(280.dp)) {
                MetoGlassSurface(shape = MaterialTheme.shapes.extraLarge) {
                    MenuReactionStrip(
                        reactions = MessageActionsMenuPreviewData.reactions,
                        selected = null,
                        enabled = reactionBar.enabled,
                        supportingTextRes = reactionBar.supportingTextRes,
                        onSelect = {},
                        onOpenReactionPicker = {},
                    )
                }
            }
        }
    }
}
