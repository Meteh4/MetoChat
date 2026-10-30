@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.createchat.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.contacts.impl.ui.createchat.FriendOptionUi

/**
 * A friend to start the chat with: a person tile that is a radio button — the whole tile answers
 * the tap and the chosen one is lit; the radio at the end only shows the choice.
 */
@Composable
internal fun FriendOptionItem(
    friend: FriendOptionUi,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val haptics = rememberMetoHaptics()
    UserTile(
        title = friend.contact.displayName,
        avatarUrl = friend.contact.avatarUrl,
        userId = friend.contact.id,
        modifier = modifier,
        supportingText = friend.contact.handle,
        isOnline = friend.isOnline,
        onClick = {
            haptics.toggled(!selected)
            onClick()
        },
        enabled = enabled,
        selected = selected,
        role = Role.RadioButton,
        trailing = { MetoRadioButton(selected = selected, onClick = null, enabled = enabled) },
    )
}
