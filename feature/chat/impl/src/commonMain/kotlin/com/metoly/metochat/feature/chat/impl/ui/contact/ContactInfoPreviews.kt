@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import kotlinx.collections.immutable.persistentListOf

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

/** A populated, muted conversation with video and groups in common. */
@Preview
@Composable
private fun ContactInfoSharedMediaPreview() {
    MetoChatTheme(darkTheme = true) {
        ContactInfoScreen(
            state = ContactInfoUi(
                profile = PreviewContactProfile,
                conversationId = "conv-ayse",
                relationship = RelationshipUi.Friends,
                muteEnd = MuteEndUi.Forever,
                media = ContactMediaUi(
                    isLoaded = true,
                    count = 3,
                    recent = persistentListOf(
                        ContactMediaThumbUi("photo", 0, null, isVideo = false),
                        ContactMediaThumbUi("video", 0, null, isVideo = true),
                        ContactMediaThumbUi("photo-two", 0, null, isVideo = false),
                    ),
                ),
                groupsInCommon = persistentListOf(CommonGroupUi(
                    conversationId = "group",
                    title = "Weekend plans",
                    photoPath = null,
                    memberCount = 5,
                )),
            ),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}

/** A profile without an existing chat does not show chat-only actions or sections. */
@Preview
@Composable
private fun ContactInfoNoChatPreview() {
    MetoChatTheme(darkTheme = false) {
        ContactInfoScreen(
            state = ContactInfoUi(profile = PreviewContactProfile, relationship = RelationshipUi.None),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}

@Preview
@Composable
private fun ContactInfoUnavailablePreview() {
    MetoChatTheme(darkTheme = false) {
        ContactInfoScreen(
            state = ContactInfoUi(isUnavailable = true),
            toastState = MetoToastState(),
            onAction = {},
            navigation = NoOpContactNavigation,
        )
    }
}
