package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.haptics.MetoHaptics
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_media_editor_trim_strip
import com.metoly.metochat.feature.chat.impl.ui.model.VideoFrameUi
import kotlin.math.abs
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.stringResource

/** What the strip tells its screen while a finger is on it; fractions are of the whole video. */
@Stable
internal class TrimStripCallbacks(
    /** A handle or the playhead was taken hold of: playback pauses for the frames to be looked at. */
    val onGrab: () -> Unit,
    /** The finger moved to [fraction]: the video shows that frame. */
    val onScrub: (fraction: Float) -> Unit,
    val onRelease: () -> Unit,
    /** A tap on the kept part: the video goes there. */
    val onTap: (fraction: Float) -> Unit,
)

/** What a finger on the strip is moving. */
private enum class Grip { Start, End, Playhead }

/**
 * The trim strip (ADR 0028): a row of frames across the whole video with the kept part framed
 * in the primary colour between two handles, the rest dimmed, and the playhead over the frame
 * that plays. The handles drag the trim's bounds ([VideoTrimState]), the kept part scrubs and
 * seeks the video. The frames fill the strip edge to edge, each a sliver of its moment, as the
 * trim bars of the system editors do.
 */
@Composable
internal fun VideoTrimStrip(
    state: VideoTrimState,
    frames: ImmutableList<VideoFrameUi>,
    playheadFraction: () -> Float,
    callbacks: TrimStripCallbacks,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val description = stringResource(Res.string.chat_media_editor_trim_strip)
    val primary = MaterialTheme.colorScheme.primary
    val shape = MaterialTheme.shapes.medium
    val handleWidthPx = with(LocalDensity.current) { HandleWidth.toPx() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(StripHeight)
            .semantics { contentDescription = description },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = HandleWidth)
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        ) {
            frames.forEach { frame -> VideoFrame(frame = frame, modifier = Modifier.weight(1f).fillMaxHeight()) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawTrim(state, primary, shape.topStart.toPx(size, this), handleWidthPx, playheadFraction())
                }
                .trimGestures(state, callbacks, handleWidthPx, haptics),
        )
    }
}

/** A tap on the kept part seeks; a drag moves the handle or the playhead under the finger. */
private fun Modifier.trimGestures(
    state: VideoTrimState,
    callbacks: TrimStripCallbacks,
    handleWidthPx: Float,
    haptics: MetoHaptics,
): Modifier = this
    .pointerInput(state, callbacks) {
        detectTapGestures { offset ->
            val fraction = StripGeometry(size.width.toFloat(), handleWidthPx).fractionAt(offset.x)
            if (fraction in state.startFraction..state.endFraction) callbacks.onTap(fraction)
        }
    }
    .pointerInput(state, callbacks) {
        var grip: Grip? = null
        var atBound = false
        detectHorizontalDragGestures(
            onDragStart = { offset ->
                grip = StripGeometry(size.width.toFloat(), handleWidthPx).gripAt(offset.x, state)
                if (grip != null) {
                    haptics.selectionChanged()
                    callbacks.onGrab()
                }
            },
            onDragEnd = { if (grip != null) callbacks.onRelease() },
            onDragCancel = { if (grip != null) callbacks.onRelease() },
            onHorizontalDrag = { change, _ ->
                val held = grip ?: return@detectHorizontalDragGestures
                change.consume()
                val fraction = StripGeometry(size.width.toFloat(), handleWidthPx).fractionAt(change.position.x)
                val bounded = when (held) {
                    Grip.Start -> state.moveStart(fraction)
                    Grip.End -> state.moveEnd(fraction)
                    Grip.Playhead -> false
                }
                if (bounded && !atBound) haptics.selectionChanged()
                atBound = bounded
                callbacks.onScrub(
                    when (held) {
                        Grip.Start -> state.startFraction
                        Grip.End -> state.endFraction
                        Grip.Playhead -> fraction.coerceIn(state.startFraction, state.endFraction)
                    },
                )
            },
        )
    }

/** Where the frames lie in a strip [width] px wide with handles of [handleWidth] px either side. */
private class StripGeometry(private val width: Float, private val handleWidth: Float) {
    private val framesWidth: Float get() = (width - 2 * handleWidth).coerceAtLeast(1f)

    fun xOf(fraction: Float): Float = handleWidth + fraction * framesWidth

    fun fractionAt(x: Float): Float = ((x - handleWidth) / framesWidth).coerceIn(0f, 1f)

    /** The handle under [x] (a handle's width around its middle), else the kept part, else nothing. */
    fun gripAt(x: Float, state: VideoTrimState): Grip? {
        val startX = xOf(state.startFraction)
        val endX = xOf(state.endFraction)
        return when {
            abs(x - (startX - handleWidth / 2)) <= handleWidth -> Grip.Start
            abs(x - (endX + handleWidth / 2)) <= handleWidth -> Grip.End
            x in startX..endX -> Grip.Playhead
            else -> null
        }
    }
}

/** The dim over the cut parts, the bracket with its handles around the kept part, the playhead. */
private fun DrawScope.drawTrim(
    state: VideoTrimState,
    primary: Color,
    cornerRadiusPx: Float,
    handleWidth: Float,
    playheadFraction: Float,
) {
    val geometry = StripGeometry(size.width, handleWidth)
    val startX = geometry.xOf(state.startFraction)
    val endX = geometry.xOf(state.endFraction)
    val barHeight = BarHeight.toPx()
    val corner = CornerRadius(cornerRadiusPx)

    // The cut parts, within the frames' rounded shape.
    val framesRect = Rect(Offset(handleWidth, 0f), Size(size.width - 2 * handleWidth, size.height))
    val frames = Path().apply { addOutline(Outline.Rounded(RoundRect(framesRect, corner))) }
    clipPath(frames) {
        val leftWidth = (startX - handleWidth).coerceAtLeast(0f)
        val rightWidth = (size.width - handleWidth - endX).coerceAtLeast(0f)
        drawRect(DimColor, topLeft = Offset(handleWidth, 0f), size = Size(leftWidth, size.height))
        drawRect(DimColor, topLeft = Offset(endX, 0f), size = Size(rightWidth, size.height))
    }

    // The bracket: a rounded block over the kept part with the middle cut out.
    val bracket = Size(endX - startX + 2 * handleWidth, size.height)
    drawRoundRect(primary, topLeft = Offset(startX - handleWidth, 0f), size = bracket, cornerRadius = corner)
    drawRect(
        Color.Transparent,
        topLeft = Offset(startX, barHeight),
        size = Size(endX - startX, size.height - 2 * barHeight),
        blendMode = BlendMode.Clear,
    )
    val grip = Size(GripWidth.toPx(), GripHeight.toPx())
    val gripY = (size.height - grip.height) / 2
    drawRoundRect(GripColor, Offset(startX - handleWidth / 2 - grip.width / 2, gripY), grip, CornerRadius(grip.width))
    drawRoundRect(GripColor, Offset(endX + handleWidth / 2 - grip.width / 2, gripY), grip, CornerRadius(grip.width))

    // The playhead, while the frame that plays is a kept one.
    if (playheadFraction in state.startFraction..state.endFraction) {
        val x = geometry.xOf(playheadFraction)
        val width = PlayheadWidth.toPx()
        drawRoundRect(PlayheadShadow, Offset(x - width, 0f), Size(width * 2, size.height), CornerRadius(width))
        drawRoundRect(Color.White, Offset(x - width / 2, 0f), Size(width, size.height), CornerRadius(width))
    }
}

private val StripHeight = 56.dp
private val HandleWidth = MetoSpacing.lg
private val BarHeight = 3.dp
private val GripWidth = 2.dp
private val GripHeight = 16.dp
private val PlayheadWidth = 3.dp
private val DimColor = Color.Black.copy(alpha = 0.55f)
private val GripColor = Color.White.copy(alpha = 0.9f)
private val PlayheadShadow = Color.Black.copy(alpha = 0.35f)
