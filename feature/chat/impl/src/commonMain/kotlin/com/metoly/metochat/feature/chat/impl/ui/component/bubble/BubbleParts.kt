@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontStyle
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.designsystem.theme.rememberMetoReduceMotion
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_cancel_upload
import com.metoly.metochat.feature.chat.impl.resources.chat_message_edited
import com.metoly.metochat.feature.chat.impl.resources.chat_message_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_message_seen
import com.metoly.metochat.feature.chat.impl.resources.chat_message_sending
import com.metoly.metochat.feature.chat.impl.resources.chat_message_sent
import com.metoly.metochat.feature.chat.impl.resources.chat_message_starred
import com.metoly.metochat.feature.chat.impl.ui.model.MessageStatusUi
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Default width for photo, video, audio-file, document, location and poll bubbles. */
internal val MediaBubbleWidth = MetoSpacing.messageMediaWidth

internal const val SECONDARY_CONTENT_ALPHA = 0.82f
private const val SCRIM_ALPHA = 0.45f
private val StatusIconSize = MetoSpacing.md
private const val STATUS_ENTER_SCALE = 0.5f
private val ProgressSize = MetoSpacing.touchTarget

/** "Edited", the time and (for own messages) delivery state, at the bottom end of a bubble. */
@Composable
internal fun MessageMeta(
    time: String,
    status: MessageStatusUi?,
    isEdited: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    isStarred: Boolean = false,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val motion = MaterialTheme.motionScheme
        // Reduce motion swaps the width change for a fade, so the meta row still reflows but does
        // not grow sideways (R-MOT-8).
        val reduceMotion = rememberMetoReduceMotion()
        val growIn = if (reduceMotion) {
            fadeIn(motion.fastEffectsSpec())
        } else {
            expandHorizontally(motion.fastSpatialSpec(), expandFrom = Alignment.End) + fadeIn(motion.fastEffectsSpec())
        }
        val growOut = if (reduceMotion) {
            fadeOut(motion.fastEffectsSpec())
        } else {
            shrinkHorizontally(motion.fastSpatialSpec(), shrinkTowards = Alignment.End) +
                fadeOut(motion.fastEffectsSpec())
        }
        // Shown as is when the row appears; slides in when the message is starred on screen.
        AnimatedVisibility(
            visible = isStarred,
            enter = growIn,
            exit = growOut,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Star),
                contentDescription = stringResource(Res.string.chat_message_starred),
                tint = color,
                modifier = Modifier.size(MetoSpacing.md),
            )
        }
        // Shown as is when the row appears; slides in when the message is edited on screen.
        AnimatedVisibility(
            visible = isEdited,
            enter = growIn,
            exit = growOut,
        ) {
            Text(
                text = stringResource(Res.string.chat_message_edited),
                style = MaterialTheme.typography.labelSmall,
                fontStyle = FontStyle.Italic,
                color = color.copy(alpha = SECONDARY_CONTENT_ALPHA),
            )
        }
        Text(
            text = time,
            style = MaterialTheme.typography.labelSmall,
            color = color.copy(alpha = SECONDARY_CONTENT_ALPHA),
        )
        if (status != null) {
            // Sending → sent → seen: each new tick pops in over the previous one — or, under reduce
            // motion, simply replaces it (R-MOT-8). The state still has to reach the eye.
            AnimatedContent(
                targetState = status,
                transitionSpec = {
                    if (reduceMotion) {
                        fadeIn(motion.fastEffectsSpec()).togetherWith(fadeOut(motion.fastEffectsSpec()))
                    } else {
                        (
                            scaleIn(motion.fastSpatialSpec(), initialScale = STATUS_ENTER_SCALE) +
                                fadeIn(motion.fastEffectsSpec())
                            ).togetherWith(fadeOut(motion.fastEffectsSpec()))
                    }
                },
                contentAlignment = Alignment.Center,
                label = "messageStatus",
            ) { shown ->
                StatusIcon(status = shown, tint = color)
            }
        }
    }
}

@Composable
private fun StatusIcon(status: MessageStatusUi, tint: Color) {
    val (icon, description) = when (status) {
        MessageStatusUi.Sending -> MetoIcons.Schedule to Res.string.chat_message_sending
        MessageStatusUi.Sent -> MetoIcons.Check to Res.string.chat_message_sent
        MessageStatusUi.Seen -> MetoIcons.DoneAll to Res.string.chat_message_seen
        MessageStatusUi.Failed -> MetoIcons.Error to Res.string.chat_message_failed
    }
    Icon(
        painter = painterResource(icon),
        contentDescription = stringResource(description),
        tint = if (status == MessageStatusUi.Failed) MaterialTheme.colorScheme.error else tint,
        modifier = Modifier.size(StatusIconSize),
    )
}

/** How long an upload may run before the ring also says how far along it is (R-MOT-11). */
private const val SLOW_UPLOAD_MILLIS = 3_000L

/** How far below the ring the number sits; the ring itself never moves. */
private val PercentageDrop = ProgressSize / 2f + MetoSpacing.sm

/**
 * Upload state over a photo or video of an own message: a ring filling with the upload
 * ([progress] 0..1, spinning while `null`), optionally with a button to cancel sending.
 *
 * The ring fills as soon as the message knows how far it is; the number underneath waits three
 * seconds before it appears, because a wait that is over in one is not worth counting — and does
 * not move the ring when it arrives (R-MOT-11). An upload whose length is genuinely unknown (a
 * video still being prepared) keeps the indeterminate spin: a percentage there would be invention.
 */
@Composable
internal fun UploadOverlay(
    progress: Float?,
    onCancel: () -> Unit,
    canCancel: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SLOW_UPLOAD_MILLIS)
        slow = true
    }
    val percentage = progress?.takeIf { slow }
    val percent = percentage?.let { (it * 100).roundToInt() }
    // Held across the fade-out: a ring leaving the screen should not count back down to zero on
    // its way out.
    var shownPercent by remember { mutableStateOf(0) }
    LaunchedEffect(percent) { percent?.let { shownPercent = it } }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(ProgressSize)
                .background(Color.Black.copy(alpha = SCRIM_ALPHA), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (progress != null) {
                CircularProgressIndicator(progress = { progress }, color = Color.White, trackColor = Color.Transparent)
            } else {
                CircularProgressIndicator(color = Color.White)
            }
            if (canCancel) {
                IconButton(onClick = onCancel) {
                    Icon(
                        painter = painterResource(MetoIcons.Close),
                        contentDescription = stringResource(Res.string.chat_media_cancel_upload),
                        tint = Color.White,
                    )
                }
            }
        }
        // The number is painted outside the ring's bounds on purpose: the ring is where the eye
        // already is, and a row that re-laid out the overlay would move the button under the thumb.
        AnimatedVisibility(
            visible = percent != null,
            enter = fadeIn(motion.fastEffectsSpec()),
            exit = fadeOut(motion.fastEffectsSpec()),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = PercentageDrop),
        ) {
            Text(
                text = "$shownPercent%",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .background(Color.Black.copy(alpha = SCRIM_ALPHA), RoundedCornerShape(percent = 50))
                    .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
            )
        }
    }
}
