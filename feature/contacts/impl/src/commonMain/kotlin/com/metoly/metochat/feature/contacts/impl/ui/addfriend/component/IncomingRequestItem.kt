package com.metoly.metochat.feature.contacts.impl.ui.addfriend.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_accept
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_reject
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.IncomingRequestUi
import org.jetbrains.compose.resources.stringResource

private val CompactButtonPadding = PaddingValues(horizontal = MetoSpacing.md)
private val ProgressSize = 24.dp

/** A pending friend request with Reject (neutral) and Accept (primary) buttons. */
@Composable
internal fun IncomingRequestItem(
    request: IncomingRequestUi,
    onRespond: (accept: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = request.requester.nickname,
            fullName = request.requester.fullName,
            avatarUrl = request.requester.avatarUrl,
        ) {
            if (request.isResponding) {
                CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = 2.dp)
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = { onRespond(false) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.outlineVariant,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        contentPadding = CompactButtonPadding,
                    ) {
                        Text(stringResource(Res.string.add_friend_action_reject))
                    }
                    Button(
                        onClick = { onRespond(true) },
                        contentPadding = CompactButtonPadding,
                    ) {
                        Text(stringResource(Res.string.add_friend_action_accept))
                    }
                }
            }
        }
    }
}
