@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import kotlinx.collections.immutable.persistentListOf

/**
 * A page of the picker: a person, a group with its photo path (a preview has nothing to load, so
 * both wear their glyph), a person named by their handle, and a group nobody has titled yet.
 */
private val PreviewTargets = persistentListOf(
    ForwardTargetUi(conversationId = "c1", title = "Alex Rivera", handle = "@alex"),
    ForwardTargetUi(conversationId = "g1", title = "Product Engineering", memberCount = 6, isGroup = true),
    ForwardTargetUi(conversationId = "c2", title = "@sam", handle = "@sam"),
    ForwardTargetUi(conversationId = "g2", title = "", memberCount = 1, isGroup = true),
)

@Preview
@Composable
private fun ForwardSheetLightPreview() {
    ForwardPreview(ForwardUiState(isLoading = false, targets = PreviewTargets), darkTheme = false)
}

/** Offline, with a group being forwarded into: the banner, and the spinner in that row's place. */
@Preview
@Composable
private fun ForwardSheetDarkPreview() {
    ForwardPreview(
        ForwardUiState(
            isLoading = false,
            targets = PreviewTargets,
            isOffline = true,
            forwardingTargetId = "g1",
        ),
        darkTheme = true,
    )
}

@Preview
@Composable
private fun ForwardSheetEmptyPreview() {
    ForwardPreview(ForwardUiState(isLoading = false))
}

@Preview
@Composable
private fun ForwardSheetLoadingPreview() {
    ForwardPreview(ForwardUiState())
}

@Composable
private fun ForwardPreview(state: ForwardUiState, darkTheme: Boolean = false) {
    MetoChatTheme(darkTheme = darkTheme) {
        ForwardMessagesScreen(state = state, toastState = rememberMetoToastState(), onAction = {})
    }
}
