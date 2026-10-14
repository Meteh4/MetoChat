package com.metoly.metochat.feature.contacts.impl.ui.createchat.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.contacts.impl.ui.createchat.FriendOptionUi

/** A single-choice friend row; the whole row toggles its radio selection. */
@Composable
internal fun FriendOptionItem(
    friend: FriendOptionUi,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberMetoHaptics()
    val containerColor by animateColorAsState(
        targetValue = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "friendSelectionContainer",
    )
    Surface(
        modifier = modifier.selectable(
            selected = selected,
            role = Role.RadioButton,
            onClick = {
                haptics.toggled(!selected)
                onClick()
            },
        ),
        shape = MaterialTheme.shapes.large,
        color = containerColor,
    ) {
        UserListItem(
            nickname = friend.contact.nickname,
            fullName = friend.contact.fullName,
            avatarUrl = friend.contact.avatarUrl,
            isOnline = friend.isOnline,
        ) {
            // The row owns selection semantics and click handling; this only reflects its state.
            MetoRadioButton(selected = selected, onClick = null)
        }
    }
}
