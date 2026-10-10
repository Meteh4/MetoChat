package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Motion and geometry of the selection lens of a [MetoGlassNavigationBar].
 *
 * Positions are measured in tab cells: `0f` is the first tab, `1f` the second. The lens is
 * centred on `(position + 0.5) * cellWidth`. While the finger drags it, [position] follows the
 * finger; otherwise it is driven by the settle animation. Every value is read only in draw or
 * layer lambdas, so moving the lens never recomposes the bar (PROJECT_RULES R-MOT-4).
 */
@Stable
internal class MetoLensState(
    initialPosition: Float,
    private val itemCount: Int,
    val lensWidthPx: Float,
    val insetYPx: Float,
    private val scope: CoroutineScope,
    private val settleSpec: FiniteAnimationSpec<Float>,
) {
    /** Light under the finger while the lens is pressed or dragged (Haze interactive glass). */
    val interactionSource: MutableInteractionSource = MutableInteractionSource()

    private val settle = Animatable(initialPosition)
    private val dragPosition = mutableFloatStateOf(initialPosition)
    private val dragVelocity = mutableFloatStateOf(0f)
    private val dragging = mutableStateOf(false)
    private val barWidth = mutableFloatStateOf(0f)
    private val barHeight = mutableFloatStateOf(0f)
    private var settleJob: Job? = null
    private var travelling = false
    private var currentPress: PressInteraction.Press? = null
    private val pressedFlag = mutableStateOf(false)
    private val settling = mutableStateOf(false)

    /** Counts settle animations, so a cancelled one cannot clear the flag of its successor. */
    private var settleToken = 0

    /**
     * True while the lens is pressed, dragged or settling. Only then is it drawn as glass; at rest it
     * is a plain tinted disc, so the bar does no blur work while idle.
     */
    val isActive: State<Boolean> = derivedStateOf { pressedFlag.value || dragging.value || settling.value }

    /** Whether a finger is moving the lens. Plain read: never used by composition. */
    val isDragging: Boolean get() = dragging.value

    /** The lens position in tab cells, from the finger while dragging, else from the settle. */
    val position: Float get() = if (dragging.value) dragPosition.floatValue else settle.value

    /** Velocity in tab cells per second, continuous across the release of a drag. */
    val velocity: Float get() = if (dragging.value) dragVelocity.floatValue else settle.velocity

    /** Width of one tab, in pixels. */
    val cellPx: Float get() = barWidth.floatValue / itemCount

    /** Width of the whole bar, in pixels. */
    val barWidthPx: Float get() = barWidth.floatValue

    /** Horizontal centre of the lens along the bar, in pixels. */
    val centerXPx: Float get() = (position + 0.5f) * cellPx

    /** Stores the bar size measured in the layout phase. */
    fun updateBarSize(width: Float, height: Float) {
        barWidth.floatValue = width
        barHeight.floatValue = height
    }

    /** Horizontal scale of the lens: pressed swell, plus a stretch along the direction of motion. */
    fun lensScaleX(pressScale: Float): Float {
        // Active lens widens horizontally on top of the press swell; height is unchanged.
        val pressed = ((pressScale - 1f) / PRESS_SCALE_SPAN).coerceIn(0f, 1f)
        return pressScale * (1f + stretch()) * (1f + PRESSED_WIDEN * pressed)
    }

    /** Vertical scale of the lens: pressed swell, squeezed a little while it stretches. */
    fun lensScaleY(pressScale: Float): Float = pressScale * (1f - stretch() * SQUASH)

    /**
     * The lens in bar coordinates, with its current scale. Its unscaled size is one tab minus the
     * inset on each side, the same box the lens layer is laid out in.
     */
    fun lensRect(scaleX: Float, scaleY: Float): Rect {
        val cell = cellPx
        val height = barHeight.floatValue
        val width = lensWidthPx
        val lensHeight = height - 2f * insetYPx
        val centerX = (position + 0.5f) * cell
        val centerY = height / 2f
        return Rect(
            left = centerX - width * scaleX / 2f,
            top = centerY - lensHeight * scaleY / 2f,
            right = centerX + width * scaleX / 2f,
            bottom = centerY + lensHeight * scaleY / 2f,
        )
    }

    /** Stops any settle animation so a gesture can take over the lens. */
    fun cancelSettle() {
        settleJob?.cancel()
        settleJob = null
        // Invalidates the cancelled animation, so its end cannot clear whatever comes next.
        settleToken++
        settling.value = false
        endTravel()
    }

    /**
     * A tap on a far tab: the lens travels there as if dragged. It swells and stretches on the way,
     * and lets go when it arrives, so the tap reads as the same motion as a drag.
     */
    fun travelTo(target: Float) {
        cancelSettle()
        val token = ++settleToken
        settling.value = true
        pressAtCentre()
        travelling = true
        settleJob = scope.launch {
            try {
                settle.animateTo(target, settleSpec, settle.velocity)
            } finally {
                if (token == settleToken) {
                    settling.value = false
                    endTravel()
                }
            }
        }
    }

    /** Presses the lens at its centre, as a finger would hold it. */
    private fun pressAtCentre() {
        val halfWidth = lensWidthPx / 2f
        val halfHeight = (barHeight.floatValue - 2f * insetYPx) / 2f
        press(Offset(halfWidth, halfHeight))
    }

    /** Lets go of the press that [travelTo] started, if it is still the one held. */
    private fun endTravel() {
        if (travelling) {
            travelling = false
            release()
        }
    }

    /** Animates the lens to [target] with the theme's spatial spring, starting at [initialVelocity]. */
    fun settleTo(target: Float, initialVelocity: Float = settle.velocity) {
        cancelSettle()
        val token = ++settleToken
        settling.value = true
        settleJob = scope.launch {
            try {
                settle.animateTo(target, settleSpec, initialVelocity)
            } finally {
                if (token == settleToken) settling.value = false
            }
        }
    }

    /** A finger started moving the lens from wherever it is now. */
    fun beginDrag() {
        cancelSettle()
        dragPosition.floatValue = settle.value
        dragVelocity.floatValue = 0f
        dragging.value = true
    }

    /** Moves the lens to [position] (tab cells) with the finger, at [velocity] cells per second. */
    fun dragTo(position: Float, velocity: Float) {
        dragPosition.floatValue = position
        dragVelocity.floatValue = velocity
    }

    /**
     * The finger lifted: the lens keeps its release velocity and settles onto [target]. The drag
     * ends in the settle coroutine, after the settle value has taken over the drag position, so
     * the lens never jumps back.
     */
    fun endDrag(target: Float) {
        cancelSettle()
        val from = dragPosition.floatValue
        val releaseVelocity = dragVelocity.floatValue
        val token = ++settleToken
        settling.value = true
        // UNDISPATCHED: the snap and the end of the drag happen in this frame, so a tap that
        // cancels the settle right after the release cannot leave the lens stuck in its drag.
        settleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                settle.snapTo(from)
                dragging.value = false
                settle.animateTo(target, settleSpec, releaseVelocity)
            } finally {
                if (token == settleToken) settling.value = false
            }
        }
    }

    /** Lights the lens under the finger at [local], a point in the lens' own coordinates. */
    fun press(local: Offset) {
        release()
        val pressed = PressInteraction.Press(local)
        currentPress = pressed
        pressedFlag.value = true
        interactionSource.tryEmit(pressed)
    }

    /** Lets go of the lens' press, if any. */
    fun release() {
        currentPress?.let { interactionSource.tryEmit(PressInteraction.Release(it)) }
        currentPress = null
        pressedFlag.value = false
    }

    private fun stretch(): Float =
        (abs(velocity) * STRETCH_PER_CELL_PER_SECOND).coerceAtMost(MAX_STRETCH)
}

/** Remembers the [MetoLensState] of a bar that shows [itemCount] tabs, starting at [selectedIndex]. */
@Composable
internal fun rememberMetoLensState(
    selectedIndex: Int,
    itemCount: Int,
    lensWidthPx: Float,
    insetYPx: Float,
): MetoLensState {
    val scope = rememberCoroutineScope()
    val settleSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    return remember(itemCount, lensWidthPx, insetYPx, settleSpec) {
        MetoLensState(
            initialPosition = selectedIndex.toFloat(),
            itemCount = itemCount,
            lensWidthPx = lensWidthPx,
            insetYPx = insetYPx,
            scope = scope,
            settleSpec = settleSpec,
        )
    }
}

/**
 * Draws the block with its output clipped to [rect] ([ClipOp.Intersect]) or to everything outside
 * it ([ClipOp.Difference]). The tab labels use this to show the selected colour only inside the
 * lens, which is how the focused colour is revealed as the lens moves.
 */
internal inline fun DrawScope.clipToRect(rect: Rect, clipOp: ClipOp, block: () -> Unit) {
    val canvas = drawContext.canvas
    canvas.save()
    canvas.clipRect(rect.left, rect.top, rect.right, rect.bottom, clipOp)
    block()
    canvas.restore()
}

/** How far a fast lens stretches along its motion, at most. */
private const val MAX_STRETCH = 0.12f

/** Stretch per tab cell per second of lens velocity. */
private const val STRETCH_PER_CELL_PER_SECOND = 0.02f

/** Extra horizontal growth of the lens at full press, on top of the press swell. */
private const val PRESSED_WIDEN = 0.15f

/** Press scale range above 1 (the bar's pressed scale minus one). */
private const val PRESS_SCALE_SPAN = 0.3f

/** Share of the stretch taken from the lens' height. */
private const val SQUASH = 0.5f
