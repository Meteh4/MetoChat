@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.UserTile
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_accept
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_reject
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.IncomingRequestUi
import org.jetbrains.compose.resources.stringResource

private val CompactButtonPadding = PaddingValues(horizontal = MetoSpacing.md)
private val ProgressSize = MetoSpacing.xl

/**
 * Someone who asked to be friends, as a tile with the answer at its end: Reject (neutral) and
 * Accept (primary), which give way to a progress ring while the answer is on its way.
 */
@Composable
internal fun IncomingRequestItem(
    request: IncomingRequestUi,
    onRespond: (accept: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    UserTile(
        title = request.requester.displayName,
        avatarUrl = request.requester.avatarUrl,
        userId = request.requester.id,
        modifier = modifier,
        supportingText = request.requester.handle,
        trailing = {
            AnimatedContent(
                targetState = request.isResponding,
                transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.fastSpatialSpec())) togetherWith
                        (fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.fastSpatialSpec()))
                },
                contentAlignment = Alignment.Center,
                label = "incomingFriendRequestAction",
            ) { isResponding ->
                if (isResponding) {
                    CircularProgressIndicator(modifier = Modifier.size(ProgressSize), strokeWidth = MetoSpacing.xxs)
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = {
                                haptics.selectionChanged()
                                onRespond(false)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                            contentPadding = CompactButtonPadding,
                        ) {
                            Text(stringResource(Res.string.add_friend_action_reject))
                        }
                        Button(
                            onClick = {
                                haptics.success()
                                onRespond(true)
                            },
                            contentPadding = CompactButtonPadding,
                        ) {
                            Text(stringResource(Res.string.add_friend_action_accept))
                        }
                    }
                }
            }
        },
    )
}
