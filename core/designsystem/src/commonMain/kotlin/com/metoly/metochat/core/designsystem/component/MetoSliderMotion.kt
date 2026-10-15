package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * Motion of a [MetoSlider]'s thumb: **one** place along the track — a fraction, 0 at the range's
 * start and 1 at its end — that never jumps. When the caller's value changes (a tap, a key, a
 * player's position ticks, a change from outside) the thumb springs to the new place on the motion
 * scheme's spatial spring, from wherever it is and with the velocity it has, so rapid changes
 * retarget one animation. When a finger takes hold of the track the thumb glides from where it is
 * to the finger on the same spring and from then on moves 1:1 with it: the finger is followed
 * exactly, and only the distance the thumb had to make up is sprung ([catchUp]). When the finger
 * lifts, the spring takes over again exactly where the finger left the thumb. [fraction] is read in
 * draw and layout lambdas only, so a moving thumb never recomposes the slider (R-MOT-4).
 */
@Stable
internal class MetoSliderMotion(
    initial: Float,
    private val spec: FiniteAnimationSpec<Float>,
    private val scope: CoroutineScope,
) {
    /** The thumb's place while no finger holds it: at the value, or springing to it. */
    private val settle = Animatable(initial)

    /** While held: how far the thumb still is from the finger, springing to 0. */
    private val catchUp = Animatable(0f)
    private val finger = mutableFloatStateOf(initial)
    private val held = mutableStateOf(false)

    /** The thumb's place: the finger plus what is left to catch up while held, else the spring. */
    val fraction: Float
        get() = (if (held.value) finger.floatValue + catchUp.value else settle.value).coerceIn(0f, 1f)

    /**
     * Springs the thumb to [target] from wherever it is, interrupting any spring under way. Ignored
     * while a finger holds the thumb: the release settles it. Suspends until it arrives or a newer
     * target interrupts it.
     */
    suspend fun settleTo(target: Float) {
        if (held.value) return
        settle.animateTo(target, spec)
    }

    /**
     * A finger took the track at [at]: the thumb glides there from where it is, then follows the
     * finger. A second hold while one is being let go only moves the finger.
     */
    fun hold(at: Float) {
        if (held.value) {
            moveTo(at)
            return
        }
        finger.floatValue = at
        // UNDISPATCHED: the hand-over happens in this frame. `held` flips only once the catch-up is
        // set from the place the spring stopped at, so no frame reads the finger without it.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            settle.stop()
            catchUp.snapTo(settle.value - at)
            held.value = true
            catchUp.animateTo(0f, spec)
        }
    }

    /** The finger moved to [at]; the thumb moves with it, keeping whatever catch-up it has left. */
    fun moveTo(at: Float) {
        finger.floatValue = at
    }

    /**
     * The finger lifted. The spring takes the thumb exactly where the finger left it, finishes the
     * catch-up to the finger's place with the velocity it had, and then — should the caller's value
     * rest elsewhere ([rest]: a caller that rounds, clamps or kept its value) — springs on to it.
     */
    fun release(rest: State<Float>) {
        if (!held.value) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val velocity = catchUp.velocity
            catchUp.stop()
            settle.snapTo(fraction)
            held.value = false
            val target = finger.floatValue
            settle.animateTo(target, spec, initialVelocity = velocity)
            if (rest.value != target) settle.animateTo(rest.value, spec)
        }
    }
}

/** Remembers the [MetoSliderMotion] of a slider whose value is at [fraction] now, resting there. */
@Composable
internal fun rememberMetoSliderMotion(fraction: Float): MetoSliderMotion {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    return remember(spec, scope) { MetoSliderMotion(initial = fraction, spec = spec, scope = scope) }
}

/**
 * The track of a [MetoSlider] as a touch and the thumb see it, in pixels: its height, from which
 * the thumb's travel follows (the thumb's centre moves from the start cap's centre to the end
 * cap's), and whether it reads right to left, so the range's start is at the right.
 */
@Immutable
internal class SliderGeometry(val trackHeightPx: Float, val mirrored: Boolean) {

    /** The thumb's centre on a track [width] px wide when the value is at [fraction]. */
    fun thumbCenterX(fraction: Float, width: Float): Float =
        thumbCenterX(fraction, width, trackHeightPx, mirrored)

    /** The fraction under a finger at [x] on a track [width] px wide. */
    fun fractionAt(x: Float, width: Float): Float =
        fractionAt(x, width, trackHeightPx, mirrored)
}

/** The [SliderGeometry] of the standard track in the current density and layout direction. */
@Composable
internal fun rememberSliderGeometry(): SliderGeometry {
    val density = LocalDensity.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(density, mirrored) {
        SliderGeometry(trackHeightPx = with(density) { MetoSpacing.sliderTrackHeight.toPx() }, mirrored = mirrored)
    }
}

/** Where [value] lies in [range] as a fraction of it, clamped to the range; 0 for an empty range. */
internal fun fractionOf(value: Float, range: ClosedFloatingPointRange<Float>): Float {
    val span = range.endInclusive - range.start
    if (span <= 0f) return 0f
    return ((value - range.start) / span).coerceIn(0f, 1f)
}

/** The value [fraction] of the way through [range]. The inverse of [fractionOf]. */
internal fun valueOf(fraction: Float, range: ClosedFloatingPointRange<Float>): Float =
    range.start + (range.endInclusive - range.start) * fraction.coerceIn(0f, 1f)

/**
 * The thumb's centre for [fraction] on a track [width] by [height] px: concentric with the start
 * cap at 0 and with the end cap at 1, so the thumb never leaves the pill; [mirrored], the start is
 * the right end.
 */
internal fun thumbCenterX(fraction: Float, width: Float, height: Float, mirrored: Boolean): Float {
    val x = height / 2f + (width - height).coerceAtLeast(0f) * fraction.coerceIn(0f, 1f)
    return if (mirrored) width - x else x
}

/** The fraction under a finger at [x]: the inverse of [thumbCenterX], clamped to the travel. */
internal fun fractionAt(x: Float, width: Float, height: Float, mirrored: Boolean): Float {
    val travel = width - height
    if (travel <= 0f) return 0f
    val along = if (mirrored) width - x else x
    return ((along - height / 2f) / travel).coerceIn(0f, 1f)
}

/**
 * How strongly the light is cast at [fraction]: nothing at the start of the range, full once the
 * thumb has travelled [BEAM_FADE_IN] of the track, so an empty slider shows no light under its
 * thumb and the light does not blink on at the first pixel.
 */
internal fun beamAlpha(fraction: Float): Float = (fraction / BEAM_FADE_IN).coerceIn(0f, 1f)

/** Whether [fraction] rests on either end of the range — where a drag is felt arriving (R-FB-2). */
internal fun isAtEnd(fraction: Float): Boolean = fraction <= 0f || fraction >= 1f

/**
 * Where a key takes a thumb at [fraction]: the arrows a hundredth of the range — left and right
 * along the track, so they swap when [mirrored] — Page Up and Page Down a tenth, Home and End to
 * the ends; `null` for any other key. Clamped to the range.
 */
internal fun keyboardTarget(key: Key, fraction: Float, mirrored: Boolean): Float? {
    val forward = if (mirrored) -KEY_STEP else KEY_STEP
    val target = when (key) {
        Key.DirectionRight -> fraction + forward
        Key.DirectionLeft -> fraction - forward
        Key.DirectionUp -> fraction + KEY_STEP
        Key.DirectionDown -> fraction - KEY_STEP
        Key.PageUp -> fraction + KEY_PAGE
        Key.PageDown -> fraction - KEY_PAGE
        Key.MoveHome -> 0f
        Key.MoveEnd -> 1f
        else -> return null
    }
    return target.coerceIn(0f, 1f)
}

/** The thumb's diameter at rest as a share of the track's height: inside the pill, the toggle's disc. */
internal const val THUMB_DIAMETER_FRACTION = 0.625f

/** The lens' diameter as a share of the track's height: past the pill, the press lens' own swell. */
internal const val LENS_DIAMETER_FRACTION = 1.5f

/** The travel over which the light comes on: about half a cap's width on a track of usual length. */
private const val BEAM_FADE_IN = 0.04f

/** One arrow key: a hundredth of the range, Material's keyboard step for an unstepped slider. */
private const val KEY_STEP = 0.01f

/** One page key: a tenth of the range. */
private const val KEY_PAGE = 0.1f
