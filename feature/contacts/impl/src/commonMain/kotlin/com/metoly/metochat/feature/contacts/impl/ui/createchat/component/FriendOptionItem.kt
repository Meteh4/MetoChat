package com.metoly.metochat.feature.contacts.impl.ui.createchat.component

import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.contacts.impl.ui.createchat.FriendOptionUi

/** A selectable friend row; the whole row toggles the check box. */
@Composable
internal fun FriendOptionItem(
    friend: FriendOptionUi,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        checked = selected,
        onCheckedChange = { onClick() },
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = friend.contact.nickname,
            fullName = friend.contact.fullName,
            avatarUrl = friend.contact.avatarUrl,
            isOnline = friend.isOnline,
        ) {
            // The row handles the click; the check box only shows the state.
            Checkbox(checked = selected, onCheckedChange = null)
        }
    }
}
