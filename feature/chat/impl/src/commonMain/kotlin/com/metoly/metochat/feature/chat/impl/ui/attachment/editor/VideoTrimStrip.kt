@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoRangeActiveThumb
import com.metoly.metochat.core.designsystem.component.MetoRangeSlider
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.component.MetoSliderDefaults
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.format.MediaFormatter
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_strip
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

/** What the strip tells its screen while a finger is on it; fractions are of the whole video. */
@Stable
internal class TrimStripCallbacks(
    /** A handle, window or playhead was taken hold of: playback pauses for the frames to be looked at. */
    val onGrab: () -> Unit,
    /** The finger moved to [fraction]: the video shows that frame. */
    val onScrub: (fraction: Float) -> Unit,
    val onRelease: () -> Unit,
    /** A tap on the kept part: the video goes there. */
    val onTap: (fraction: Float) -> Unit,
)

/**
 * The trim strip (ADR 0028), built on [MetoRangeSlider]: a filmstrip of frames across the whole
 * video framed inside the app's lit liquid-glass range bracket. It features press-lens handles,
 * spring-driven handle and playhead motion, long-press window panning, a shimmer placeholder while
 * frames load, and a floating glass timestamp loupe above the active grip.
 */
@Composable
internal fun VideoTrimStrip(
    state: VideoTrimState,
    frames: ImmutableList<VideoFrameUi>,
    playheadFraction: () -> Float,
    callbacks: TrimStripCallbacks,
    modifier: Modifier = Modifier,
    tooLarge: Boolean = false,
) {
    val description = stringResource(Res.string.chat_media_editor_trim_strip)
    var activeThumb by remember { mutableStateOf<MetoRangeActiveThumb?>(null) }
    var lastHeldThumb by remember { mutableStateOf(MetoRangeActiveThumb.Start) }
    var scrubPlayhead by remember { mutableFloatStateOf(state.startFraction) }

    val scheme = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val coreColor by animateColorAsState(
        targetValue = if (tooLarge) scheme.error else scheme.primary,
        animationSpec = motion.defaultEffectsSpec(),
        label = "trimCoreColor",
    )
    val glowColor by animateColorAsState(
        targetValue = if (tooLarge) scheme.errorContainer else scheme.primaryContainer,
        animationSpec = motion.defaultEffectsSpec(),
        label = "trimGlowColor",
    )
    val colors = MetoSliderDefaults.colors(coreColor = coreColor, glowColor = glowColor)

    Column(modifier = modifier.fillMaxWidth()) {
        TrimTimeBubble(
            state = state,
            activeThumb = activeThumb,
            lastHeldThumb = lastHeldThumb,
            scrubPlayhead = scrubPlayhead,
            accentColor = coreColor,
        )
        MetoRangeSlider(
            value = state.startFraction..state.endFraction,
            onValueChange = { nextRange -> state.moveRange(nextRange) },
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = description },
            minSpan = state.minSpanFraction,
            playhead = playheadFraction,
            onPlayheadChange = { fraction ->
                scrubPlayhead = fraction
                if (activeThumb != null) callbacks.onScrub(fraction) else callbacks.onTap(fraction)
            },
            onValueChangeFinished = {
                state.commit()
                callbacks.onRelease()
            },
            onActiveThumbChange = { thumb ->
                activeThumb = thumb
                if (thumb != null) {
                    lastHeldThumb = thumb
                    callbacks.onGrab()
                }
            },
            colors = colors,
        ) {
            TrimFilmstripContent(frames = frames)
        }
    }
}

@Composable
private fun TrimFilmstripContent(frames: ImmutableList<VideoFrameUi>) {
    if (frames.isEmpty()) {
        MetoShimmer(modifier = Modifier.fillMaxSize())
        return
    }
    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        frames.forEachIndexed { index, frame ->
            VideoFrame(frame = frame, modifier = Modifier.weight(1f).fillMaxHeight())
            if (index < frames.lastIndex) {
                Box(
                    modifier = Modifier
                        .width(FrameDividerWidth)
                        .fillMaxHeight()
                        .background(FrameDividerColor),
                )
            }
        }
    }
}

@Composable
private fun TrimTimeBubble(
    state: VideoTrimState,
    activeThumb: MetoRangeActiveThumb?,
    lastHeldThumb: MetoRangeActiveThumb,
    scrubPlayhead: Float,
    accentColor: Color,
) {
    val visible = activeThumb != null
    val motion = MaterialTheme.motionScheme
    val scale by animateFloatAsState(
        targetValue = if (visible) 1f else BUBBLE_REST_SCALE,
        animationSpec = motion.fastSpatialSpec(),
        label = "trimBubbleScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = motion.fastEffectsSpec(),
        label = "trimBubbleAlpha",
    )
    val targetThumb = activeThumb ?: lastHeldThumb
    val targetFraction = when (targetThumb) {
        MetoRangeActiveThumb.Start -> state.startFraction
        MetoRangeActiveThumb.End -> state.endFraction
        MetoRangeActiveThumb.Playhead -> scrubPlayhead.coerceIn(state.startFraction, state.endFraction)
        MetoRangeActiveThumb.Window -> (state.startFraction + state.endFraction) / 2f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = motion.fastSpatialSpec(),
        label = "trimBubbleFraction",
    )
    val label = when (targetThumb) {
        MetoRangeActiveThumb.Start -> MediaFormatter.preciseDuration(state.startMillis)
        MetoRangeActiveThumb.End -> MediaFormatter.preciseDuration(state.endMillis)
        MetoRangeActiveThumb.Playhead -> {
            val millis = (scrubPlayhead * state.durationMillis).roundToLong().coerceIn(state.startMillis, state.endMillis)
            MediaFormatter.preciseDuration(millis)
        }
        MetoRangeActiveThumb.Window -> {
            val start = MediaFormatter.preciseDuration(state.startMillis)
            val end = MediaFormatter.preciseDuration(state.endMillis)
            "$start – $end"
        }
    }
    val handleInsetPx = with(LocalDensity.current) { MetoSpacing.trimHandleWidth.toPx() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = MetoSpacing.xs)
            .placeBubbleAt(animatedFraction, handleInsetPx)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
                transformOrigin = BubbleTransformOrigin
            },
    ) {
        MetoGlassSurface(
            shape = CircleShape,
            tint = MetoGlassDefaults.chromeTint,
        ) {
            Text(
                text = label,
                modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = accentColor,
            )
        }
    }
}

private fun Modifier.placeBubbleAt(
    fraction: Float,
    handleInsetPx: Float,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0))
    val width = constraints.maxWidth
    val span = (width - 2f * handleInsetPx).coerceAtLeast(1f)
    val anchorX = handleInsetPx + fraction.coerceIn(0f, 1f) * span
    val maxX = (width - placeable.width).coerceAtLeast(0)
    val x = (anchorX - placeable.width / 2f).roundToInt().coerceIn(0, maxX)
    layout(width, placeable.height) {
        placeable.placeRelative(x, 0)
    }
}

private val FrameDividerWidth = 1.dp
private val FrameDividerColor = Color.Black.copy(alpha = 0.22f)
private val BubbleTransformOrigin = TransformOrigin(0.5f, 1f)
private const val BUBBLE_REST_SCALE = 0.85f
