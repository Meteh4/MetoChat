package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import kotlinx.collections.immutable.persistentListOf

private val PreviewGroups = persistentListOf(
    GroupRowUi(
        id = "design-circle",
        title = "Design Circle",
        memberCount = 8,
        unreadCount = 3,
    ),
    GroupRowUi(
        id = "weekend-hikers",
        title = "Weekend Hikers",
        memberCount = 5,
        unreadCount = 0,
    ),
    GroupRowUi(
        id = "project-lantern",
        title = "Project Lantern",
        memberCount = 12,
        unreadCount = 1,
    ),
)

@Preview
@Composable
private fun GroupsLightPreview() {
    GroupsPreview(darkTheme = false)
}

@Preview
@Composable
private fun GroupsDarkPreview() {
    GroupsPreview(darkTheme = true)
}

@Composable
private fun GroupsPreview(darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            GroupsScreen(
                state = GroupsUiState(isLoading = false, groups = PreviewGroups),
                toastState = MetoToastState(),
                onOpenChat = {},
                onAction = {},
            )
        }
    }
}
