package com.metoly.metochat.feature.contacts.impl.ui.addfriend.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_send_request
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_request_sent
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.FoundUserUi
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.OutgoingRequestStatus
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ActionSize = 48.dp
private val ProgressSize = 24.dp

/** The search result, with a send button that turns into a progress indicator and then a check mark. */
@Composable
internal fun FoundUserItem(
    foundUser: FoundUserUi,
    onSendRequestClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = foundUser.user.nickname,
            fullName = foundUser.user.fullName,
            avatarUrl = foundUser.user.avatarUrl,
        ) {
            AnimatedContent(
                targetState = foundUser.requestStatus,
                transitionSpec = { (fadeIn() + scaleIn()) togetherWith (fadeOut() + scaleOut()) },
                contentAlignment = Alignment.Center,
                label = "OutgoingRequestStatus",
            ) { status ->
                Box(modifier = Modifier.size(ActionSize), contentAlignment = Alignment.Center) {
                    when (status) {
                        OutgoingRequestStatus.NotSent -> IconButton(onClick = onSendRequestClick) {
                            Icon(
                                painter = painterResource(MetoIcons.Send),
                                contentDescription = stringResource(Res.string.add_friend_action_send_request),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        OutgoingRequestStatus.Sending -> CircularProgressIndicator(
                            modifier = Modifier.size(ProgressSize),
                            strokeWidth = 2.dp,
                        )
                        OutgoingRequestStatus.Sent -> Icon(
                            painter = painterResource(MetoIcons.CheckCircle),
                            contentDescription = stringResource(Res.string.add_friend_request_sent),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
