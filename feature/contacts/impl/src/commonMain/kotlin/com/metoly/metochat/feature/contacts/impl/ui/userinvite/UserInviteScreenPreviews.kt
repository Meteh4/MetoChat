@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.userinvite

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi

@Preview(name = "Invite · ready · light")
@Composable
private fun UserInviteLightPreview() {
    UserInvitePreview(darkTheme = false, state = readyState())
}

@Preview(name = "Invite · ready · dark")
@Composable
private fun UserInviteDarkPreview() {
    UserInvitePreview(darkTheme = true, state = readyState())
}

@Preview(name = "Invite · request sent")
@Composable
private fun UserInviteSentPreview() {
    UserInvitePreview(
        darkTheme = false,
        state = readyState().copy(requestStatus = InviteRequestStatus.RequestSent),
    )
}

@Preview(name = "Invite · compact · 200% text", widthDp = 320, heightDp = 480, fontScale = 2f)
@Composable
private fun UserInviteLargeTextPreview() {
    UserInvitePreview(darkTheme = false, state = readyState())
}

@Preview(name = "Invite · invalid")
@Composable
private fun UserInviteInvalidPreview() {
    UserInvitePreview(darkTheme = false, state = UserInviteUiState(status = InviteLoadStatus.Invalid))
}

@Preview(name = "Invite · self")
@Composable
private fun UserInviteSelfPreview() {
    UserInvitePreview(darkTheme = false, state = UserInviteUiState(status = InviteLoadStatus.IsMe))
}

@Preview(name = "Invite · offline failure")
@Composable
private fun UserInviteFailurePreview() {
    UserInvitePreview(
        darkTheme = false,
        state = UserInviteUiState(status = InviteLoadStatus.Failed, error = FriendError.Network),
    )
}

private fun readyState(): UserInviteUiState = UserInviteUiState(
    handle = "janedoe",
    status = InviteLoadStatus.Ready,
    user = ContactUi(
        id = "jane",
        nickname = "@janedoe",
        fullName = "Jane Doe",
        avatarUrl = null,
    ),
)

@Composable
private fun UserInvitePreview(darkTheme: Boolean, state: UserInviteUiState) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            UserInviteScreen(
                state = state,
                toastState = rememberMetoToastState(),
                onAction = {},
                onOpenMyQrCode = {},
                onOpenAddFriend = {},
            )
        }
    }
}
