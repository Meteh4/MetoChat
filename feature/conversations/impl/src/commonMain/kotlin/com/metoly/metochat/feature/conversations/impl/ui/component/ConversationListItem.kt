package com.metoly.metochat.feature.conversations.impl.ui.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.conversations.impl.ui.model.ConversationItemUi

@Composable
internal fun ConversationListItem(
    conversation: ConversationItemUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = conversation.nickname,
            fullName = conversation.fullName,
            avatarUrl = conversation.avatarUrl,
            isOnline = conversation.isOnline,
        )
    }
}
