@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.blocked

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.friend.FriendError
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val previewUsers = listOf(
    BlockedUserUi(UserId("u1"), "Elif Yılmaz", "@elify", null),
    BlockedUserUi(UserId("u2"), "@marketing.bot", "@marketing.bot", null),
    BlockedUserUi(UserId("u3"), "Can Demir", "@candemir", null),
).toImmutableList()

@Composable
private fun SheetPreview(darkTheme: Boolean, state: BlockedUsersUiState) {
    MetoChatTheme(darkTheme = darkTheme) {
        BlockedUsersSheetContent(
            state = state,
            loadMoreStatus = LoadMoreStatus.Idle,
            onAction = {},
            modifier = Modifier
                .fillMaxWidth()
                .height(460.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun BlockedUsersSheetLightPreview() {
    SheetPreview(
        darkTheme = false,
        state = BlockedUsersUiState(users = previewUsers, isLoaded = true, hasMore = false),
    )
}

@Preview
@Composable
private fun BlockedUsersSheetDarkPreview() {
    SheetPreview(
        darkTheme = true,
        state = BlockedUsersUiState(users = previewUsers, isLoaded = true, hasMore = true),
    )
}

@Preview
@Composable
private fun BlockedUsersSheetEmptyPreview() {
    SheetPreview(
        darkTheme = false,
        state = BlockedUsersUiState(users = persistentListOf(), isLoaded = true),
    )
}

/** Not loaded yet: placeholders, never the "no blocked accounts" empty state (R-PAGE-4). */
@Preview
@Composable
private fun BlockedUsersSheetLoadingPreview() {
    SheetPreview(darkTheme = true, state = BlockedUsersUiState(isLoading = true))
}

/** A failed first read keeps its own face and a retry, never an empty list. */
@Preview
@Composable
private fun BlockedUsersSheetErrorPreview() {
    SheetPreview(
        darkTheme = false,
        state = BlockedUsersUiState(isLoaded = true, loadError = FriendError.Network),
    )
}
