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
import com.metoly.metochat.feature.contacts.impl.ui.model.ContactUi

@Preview
@Composable
private fun UserInviteLightPreview() {
    UserInvitePreview(darkTheme = false)
}

@Preview
@Composable
private fun UserInviteDarkPreview() {
    UserInvitePreview(darkTheme = true)
}

@Composable
private fun UserInvitePreview(darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            UserInviteScreen(
                state = UserInviteUiState(
                    handle = "janedoe",
                    status = InviteLoadStatus.Ready,
                    user = ContactUi(
                        id = "jane",
                        nickname = "@janedoe",
                        fullName = "Jane Doe",
                        avatarUrl = null,
                    ),
                ),
                toastState = rememberMetoToastState(),
                onAction = {},
                onOpenMyQrCode = {},
                onOpenAddFriend = {},
            )
        }
    }
}
