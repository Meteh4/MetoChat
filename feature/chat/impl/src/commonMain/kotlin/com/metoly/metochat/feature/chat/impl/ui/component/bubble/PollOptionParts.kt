@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoCheckbox
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_poll_voting
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.compose.resources.stringResource

private val PollBarHeight = MetoSpacing.xs
private val BusyRingSize = 18.dp
private const val BUSY_RING_DELAY_MILLIS = 400L

/** A number that slides up when it grows and down when it shrinks; [content] renders one value. */
@Composable
internal fun PollCount(value: Int, modifier: Modifier = Modifier, content: @Composable (Int) -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = value,
        modifier = modifier,
        transitionSpec = {
            val direction = if (targetState > initialState) 1 else -1
            val enter = slideInVertically(motion.fastSpatialSpec()) { height -> height * direction } +
                fadeIn(motion.fastEffectsSpec())
            val exit = slideOutVertically(motion.fastSpatialSpec()) { height -> -height * direction } +
                fadeOut(motion.fastEffectsSpec())
            enter.togetherWith(exit)
        },
        label = "pollCount",
    ) { shown -> content(shown) }
}

/** A rounded track with the option's share filled from the start; [share] and [color] are read in draw only. */
@Composable
internal fun PollShareBar(
    share: () -> Float,
    color: State<Color>,
    trackColor: Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(PollBarHeight)
            .drawBehind {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(color = trackColor, cornerRadius = radius)
                val width = size.width * share().coerceIn(0f, 1f)
                if (width > 0f) {
                    drawRoundRect(color = color.value, size = Size(width, size.height), cornerRadius = radius)
                }
            },
    )
}

/**
 * The choice marker of one option: the shared [MetoCheckbox] for multiple-choice polls and the
 * shared [MetoRadioButton] for single-choice ones, both display-only — the row owns the toggle
 * semantics. A vote that takes a while ([isBusy] past [BUSY_RING_DELAY_MILLIS]) shows a ring in
 * its place; a quick one keeps the mark's own pop.
 */
@Composable
internal fun PollChoiceIndicator(selected: Boolean, multiple: Boolean, enabled: Boolean, isBusy: Boolean) {
    val motion = MaterialTheme.motionScheme
    var showsRing by remember { mutableStateOf(false) }
    LaunchedEffect(isBusy) {
        if (!isBusy) {
            showsRing = false
        } else {
            delay(BUSY_RING_DELAY_MILLIS.milliseconds)
            showsRing = true
        }
    }
    val busyDescription = stringResource(Res.string.chat_poll_voting)
    AnimatedContent(
        targetState = showsRing,
        transitionSpec = {
            (scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()))
                .togetherWith(scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()))
        },
        contentAlignment = Alignment.Center,
        label = "pollChoiceIndicator",
    ) { ring ->
        Box(modifier = Modifier.size(MetoSpacing.checkboxSize), contentAlignment = Alignment.Center) {
            when {
                ring -> CircularProgressIndicator(
                    modifier = Modifier.size(BusyRingSize).semantics { contentDescription = busyDescription },
                    strokeWidth = MetoSpacing.xxs,
                    color = MaterialTheme.colorScheme.primary,
                )
                multiple -> MetoCheckbox(checked = selected, onCheckedChange = null, enabled = enabled)
                else -> MetoRadioButton(selected = selected, onClick = null, enabled = enabled)
            }
        }
    }
}
