@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.collections.immutable.persistentListOf

@Preview
@Composable
private fun CreateChatLightPreview() {
    CreateChatPreview(darkTheme = false)
}

@Preview
@Composable
private fun CreateChatDarkPreview() {
    CreateChatPreview(darkTheme = true)
}

@Composable
private fun CreateChatPreview(darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            CreateChatScreen(
                state = createChatPreviewState,
                toastState = rememberMetoToastState(),
                onAction = {},
                onAddFriend = {},
            )
        }
    }
}

private val createChatPreviewState = CreateChatUiState(
    isLoading = false,
    friends = persistentListOf(
        FriendOptionUi(
            contact = ContactUi(
                id = "alex",
                nickname = "@alexrivera",
                fullName = "Alex Rivera",
                avatarUrl = null,
            ),
            isOnline = true,
        ),
        FriendOptionUi(
            contact = ContactUi(
                id = "sam",
                nickname = "@samlee",
                fullName = "Sam Lee",
                avatarUrl = null,
            ),
            isOnline = false,
        ),
        FriendOptionUi(
            contact = ContactUi(
                id = "jamie",
                nickname = "@jamiepark",
                fullName = "Jamie Park",
                avatarUrl = null,
            ),
            isOnline = false,
        ),
    ),
    selectedFriendId = "alex",
    hasFriends = true,
)
