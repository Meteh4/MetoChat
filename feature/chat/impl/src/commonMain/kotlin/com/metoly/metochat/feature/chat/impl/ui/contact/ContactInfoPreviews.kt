@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.ui.time.PresenceStatusLabel

private val PreviewContactProfile = ContactProfileUi(
    userId = "user-ayse",
    displayName = "Ayse Demir",
    handle = "@aysedemir",
    avatarUrl = null,
    bio = "Product designer in Istanbul.",
)

private val NoOpContactNavigation = ContactInfoNavigation(
    onBack = {},
    onOpenConversation = {},
    onSearchConversation = {},
    onConversationDeleted = {},
    onOpenMedia = {},
    onOpenMediaItem = { _, _, _ -> },
    onOpenStarred = {},
)

@Preview
@Composable
private fun ContactInfoLastSeenLightPreview() {
    MetoChatTheme(darkTheme = false) {
        ContactInfoScreen(
            state = ContactInfoUi(
                profile = PreviewContactProfile,
                isOnline = false,
                presenceStatus = PresenceStatusLabel.MinutesAgo(12),
                conversationId = "conv-ayse",
                relationship = RelationshipUi.Friends,
            ),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}

@Preview
@Composable
private fun ContactInfoOnlineDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ContactInfoScreen(
            state = ContactInfoUi(
                profile = PreviewContactProfile,
                isOnline = true,
                presenceStatus = PresenceStatusLabel.Online,
                conversationId = "conv-ayse",
                relationship = RelationshipUi.Friends,
            ),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}

@Preview
@Composable
private fun ContactInfoHiddenPresenceDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        ContactInfoScreen(
            state = ContactInfoUi(
                profile = PreviewContactProfile,
                isOnline = false,
                presenceStatus = null,
                ownPresenceRestriction = OwnPresenceRestrictionUi.HiddenBecauseNobody,
                conversationId = "conv-ayse",
                relationship = RelationshipUi.None,
            ),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}
