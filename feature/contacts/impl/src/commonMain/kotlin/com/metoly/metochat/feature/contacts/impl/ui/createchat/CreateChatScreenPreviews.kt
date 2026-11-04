@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.collections.immutable.persistentListOf

@Preview(name = "New chat · selected friend · light")
@Composable
private fun CreateChatLightPreview() {
    CreateChatPreview(darkTheme = false)
}

@Preview(name = "New chat · selected friend · dark")
@Composable
private fun CreateChatDarkPreview() {
    CreateChatPreview(darkTheme = true)
}

@Preview(name = "New chat · no friends · light")
@Composable
private fun CreateChatNoFriendsLightPreview() {
    CreateChatPreview(darkTheme = false, state = CreateChatUiState(isLoading = false))
}

@Preview(name = "New chat · no friends · dark")
@Composable
private fun CreateChatNoFriendsDarkPreview() {
    CreateChatPreview(darkTheme = true, state = CreateChatUiState(isLoading = false))
}

@Preview(name = "New chat · loading friends")
@Composable
private fun CreateChatLoadingPreview() {
    CreateChatPreview(darkTheme = false, state = CreateChatUiState())
}

@Preview(name = "New chat · no matches · light")
@Composable
private fun CreateChatNoMatchesLightPreview() {
    CreateChatPreview(darkTheme = false, state = noMatchingPreviewState, searchText = "unknown")
}

@Preview(name = "New chat · no matches · dark")
@Composable
private fun CreateChatNoMatchesDarkPreview() {
    CreateChatPreview(darkTheme = true, state = noMatchingPreviewState, searchText = "unknown")
}

@Composable
private fun CreateChatPreview(
    darkTheme: Boolean,
    state: CreateChatUiState = createChatPreviewState,
    searchText: String = "",
) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            CreateChatScreen(
                state = state,
                toastState = rememberMetoToastState(),
                onAction = {},
                onAddFriend = {},
                searchState = rememberTextFieldState(initialText = searchText),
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

private val noMatchingPreviewState = createChatPreviewState.copy(
    friends = persistentListOf(),
    selectedFriendId = null,
    searchQuery = "unknown",
)
