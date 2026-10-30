@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.validation.UsernameValidationError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi
import kotlinx.collections.immutable.persistentListOf

@Preview(name = "Add friend · scanner available · light")
@Composable
private fun AddFriendLightPreview() {
    AddFriendPreview(darkTheme = false, canScan = true)
}

@Preview(name = "Add friend · scanner available · dark")
@Composable
private fun AddFriendDarkPreview() {
    AddFriendPreview(darkTheme = true, canScan = true)
}

@Preview(name = "Add friend · paste fallback")
@Composable
private fun AddFriendNoScannerPreview() {
    AddFriendPreview(darkTheme = false, canScan = false)
}

@Composable
private fun AddFriendPreview(darkTheme: Boolean, canScan: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
        ) {
            AddFriendScreen(
                state = addFriendPreviewState.copy(canScanQrCode = canScan),
                // The found person shows only while the field still holds their username.
                nicknameState = rememberTextFieldState(initialText = "@janedoe"),
                toastState = rememberMetoToastState(),
                onAction = {},
                onMyQrCodeClick = {},
            )
        }
    }
}

private val addFriendPreviewState = AddFriendUiState(
    me = ContactUi(id = "me", nickname = "@metoly", fullName = "Meto", avatarUrl = null),
    canScanQrCode = true,
    search = UserSearchUiState(
        foundUser = FoundUserUi(
            user = ContactUi(id = "jane", nickname = "@janedoe", fullName = "Jane Doe", avatarUrl = null),
        ),
    ),
    incomingRequests = IncomingRequestsUiState(
        isLoading = false,
        requests = persistentListOf(
            IncomingRequestUi(
                id = "request-alex",
                requester = ContactUi(
                    id = "alex",
                    nickname = "@alexrivera",
                    fullName = "Alex Rivera",
                    avatarUrl = null,
                ),
            ),
            IncomingRequestUi(
                id = "request-sam",
                requester = ContactUi(
                    id = "sam",
                    nickname = "@samlee",
                    fullName = "Sam Lee",
                    avatarUrl = null,
                ),
            ),
        ),
    ),
)

@Preview(name = "Add friend · empty · light")
@Composable
private fun AddFriendEmptyPreview() {
    AddFriendStatePreview(
        state = AddFriendUiState(
            me = addFriendPreviewState.me,
            canScanQrCode = true,
            incomingRequests = IncomingRequestsUiState(isLoading = false),
        ),
        query = "",
        darkTheme = false,
    )
}

@Preview(name = "Add friend · invalid handle · dark")
@Composable
private fun AddFriendInvalidPreview() {
    AddFriendStatePreview(
        state = addFriendPreviewState.copy(search = UserSearchUiState(nicknameError = UsernameValidationError.Invalid)),
        query = "bad handle!",
        darkTheme = true,
    )
}

@Preview(name = "Add friend · sending and responding")
@Composable
private fun AddFriendBusyPreview() {
    AddFriendStatePreview(
        state = addFriendPreviewState.copy(
            search = addFriendPreviewState.search.copy(
                foundUser = addFriendPreviewState.search.foundUser?.copy(requestStatus = OutgoingRequestStatus.Sending),
            ),
            incomingRequests = IncomingRequestsUiState(
                isLoading = false,
                requests = persistentListOf(
                    IncomingRequestUi(
                        id = "request-long",
                        requester = ContactUi(
                            id = "long-name",
                            nickname = "@alexandriamontgomery",
                            fullName = "Alexandria Catherine Montgomery-Wellington",
                            avatarUrl = null,
                        ),
                        isResponding = true,
                    ),
                ),
            ),
        ),
        query = "@janedoe",
        darkTheme = false,
    )
}

@Preview(name = "Add friend · older requests")
@Composable
private fun AddFriendMoreRequestsPreview() {
    AddFriendStatePreview(
        state = AddFriendUiState(
            incomingRequests = IncomingRequestsUiState(
                isLoading = false,
                canLoadMore = true,
                loadMoreStatus = LoadMoreStatus.Idle,
            ),
        ),
        query = "",
        darkTheme = false,
    )
}

@Composable
private fun AddFriendStatePreview(state: AddFriendUiState, query: String, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            AddFriendScreen(
                state = state,
                nicknameState = rememberTextFieldState(initialText = query),
                toastState = rememberMetoToastState(),
                onAction = {},
                onMyQrCodeClick = {},
            )
        }
    }
}
