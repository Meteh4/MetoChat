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
