@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.contacts.impl.ui.addfriend.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.feature.contacts.impl.resources.Res
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_accept
import com.metoly.metochat.feature.contacts.impl.resources.add_friend_action_reject
import com.metoly.metochat.feature.contacts.impl.ui.addfriend.IncomingRequestUi
import org.jetbrains.compose.resources.stringResource

/** The requester has room for their name; the two answers sit below instead of squeezing it. */
@Composable
internal fun IncomingRequestItem(
    request: IncomingRequestUi,
    onRespond: (accept: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val haptics = rememberMetoHaptics()
    MetoGlassSurface(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xs)) {
            UserListItem(
                nickname = request.requester.displayName,
                fullName = request.requester.handle,
                avatarUrl = request.requester.avatarUrl,
                userId = request.requester.id,
                modifier = Modifier.fillMaxWidth(),
            )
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
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(MetoSpacing.xl), strokeWidth = MetoSpacing.xxs)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                    ) {
                        MetoSecondaryButton(
                            text = stringResource(Res.string.add_friend_action_reject),
                            onClick = { haptics.selectionChanged(); onRespond(false) },
                            modifier = Modifier.weight(1f),
                        )
                        MetoPrimaryButton(
                            text = stringResource(Res.string.add_friend_action_accept),
                            onClick = { haptics.success(); onRespond(true) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}
