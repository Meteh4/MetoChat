package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * Motion of a [MetoSlider]'s thumb: **one** place along the track — a fraction, 0 at the range's
 * start and 1 at its end — that never jumps. When the caller's value changes (a tap, a key, a
 * player's position ticks, a change from outside) the thumb springs to the new place on the motion
 * scheme's spatial spring, from wherever it is and with the velocity it has, so rapid changes
 * retarget one animation — and a value that creeps a fraction of a percent at a time, at whatever
 * rate a player reports it, is smoothed into one continuous glide rather than shown tick by tick
 * ([thumbSpring]). When a finger takes hold of the track the thumb glides from where it is to the
 * finger on the same spring and from then on moves 1:1 with it: the finger is followed exactly,
 * and only the distance the thumb had to make up is sprung ([catchUp]). When the finger lifts, the
 * spring takes over again exactly where the finger left the thumb. [fraction] is read in draw and
 * layout lambdas only, so a moving thumb never recomposes the slider (R-MOT-4).
 *
 * Every hand-over — [hold], [release] — happens **synchronously**, in the caller's frame: who owns
 * the thumb and where it is are plain snapshot writes made before any coroutine runs, and the
 * springs are started afterwards. Nothing waits on an `Animatable`, which would let a release
 * overtake a hold still pending and leave the thumb in a finger's hold for good.
 */
@Stable
internal class MetoSliderMotion(
    initial: Float,
    private val spec: FiniteAnimationSpec<Float>,
    scope: CoroutineScope,
) {
    /** The thumb's springs run as children of one job, so a hand-over stops them all at once. */
    private val animations = CoroutineScope(scope.coroutineContext + Job(scope.coroutineContext[Job]))

    /**
     * The thumb's place while no finger holds it: at the value, or springing to it. A fresh
     * `Animatable` at each release, so the spring starts where the finger left the thumb without
     * suspending on a `snapTo`.
     */
    private val settle = mutableStateOf(Animatable(initial))

    /** While held: how far the thumb still is from the finger, springing to 0. Fresh at each hold. */
    private val catchUp = mutableStateOf(Animatable(0f))
    private val finger = mutableFloatStateOf(initial)
    private val held = mutableStateOf(false)

    /** The thumb's place: the finger plus what is left to catch up while held, else the spring. */
    val fraction: Float
        get() {
            val place = if (held.value) finger.floatValue + catchUp.value.value else settle.value.value
            return place.coerceIn(0f, 1f)
        }

    /**
     * Springs the thumb to [target] from wherever it is, with the velocity it has. A spring under
     * way is retargeted, not restarted: the new animation is begun while the old one still runs, so
     * `Animatable` carries its frame time and velocity over and a value that ticks every frame keeps
     * the thumb moving. Ignored while a finger holds the thumb: the release settles it.
     */
    fun settleTo(target: Float) {
        if (held.value) return
        val spring = settle.value
        if (spring.targetValue == target && (spring.isRunning || spring.value == target)) return
        animations.launch { spring.animateTo(target, spec) }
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
        val spring = settle.value
        val from = spring.value
        val velocity = spring.velocity
        animations.coroutineContext.cancelChildren()
        // The catch-up starts at the distance to the thumb's place now, so no frame reads the
        // finger without it: the hand-over is invisible.
        val lag = Animatable(from - at)
        catchUp.value = lag
        finger.floatValue = at
        held.value = true
        animations.launch { lag.animateTo(0f, spec, initialVelocity = velocity) }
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
        val from = fraction
        val velocity = catchUp.value.velocity
        val target = finger.floatValue
        animations.coroutineContext.cancelChildren()
        val spring = Animatable(from)
        settle.value = spring
        held.value = false
        animations.launch {
            spring.animateTo(target, spec, initialVelocity = velocity)
            if (rest.value != target) spring.animateTo(rest.value, spec)
        }
    }
}

/** Remembers the [MetoSliderMotion] of a slider whose value is at [fraction] now, resting there. */
@Composable
internal fun rememberMetoSliderMotion(fraction: Float): MetoSliderMotion {
    val scheme = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scope = rememberCoroutineScope()
    return remember(scheme, scope) { MetoSliderMotion(initial = fraction, spec = thumbSpring(scheme), scope = scope) }
}

/**
 * The motion scheme's spatial spring ([scheme]) in the thumb's units. A spring counts as settled
 * once it is within its visibility threshold of the target, and the threshold a spec carries by
 * default is a hundredth of the value's unit — here a hundredth of the *whole track*. A value
 * that moves less than that per change — a playing video's position, which advances a fraction
 * of a percent per frame — would then finish each retarget on its first frame and snap to the new
 * value, and the thumb would move in ticks at whatever rate the player reports. The thumb's spring
 * is therefore the scheme's spring, its feel untouched (R-MOT-1), with a threshold of
 * [THUMB_SETTLE_THRESHOLD] — under a pixel on any track — so every retarget, however small, is
 * a continuous motion that carries its velocity into the next.
 */
internal fun thumbSpring(scheme: FiniteAnimationSpec<Float>): FiniteAnimationSpec<Float> {
    val spatial = scheme as? SpringSpec<*> ?: return scheme
    return spring(
        dampingRatio = spatial.dampingRatio,
        stiffness = spatial.stiffness,
        visibilityThreshold = THUMB_SETTLE_THRESHOLD,
    )
}

/**
 * The track of a [MetoSlider] as a touch and the thumb see it, in pixels: its height, the thumb's
 * height — the track's inside its ring — from which the thumb's travel follows (the thumb's centre
 * moves from [inset] in from one end to [inset] in from the other), and whether it reads right to
 * left, so the range's start is at the right.
 */
@Immutable
internal class SliderGeometry(val trackHeightPx: Float, val thumbHeightPx: Float, val mirrored: Boolean) {

    /** The resting thumb's centre at either end of the range, in from the track's end. */
    val inset: Float = thumbInset(trackHeightPx, thumbHeightPx)

    /** The thumb's centre on a track [width] px wide when the value is at [fraction]. */
    fun thumbCenterX(fraction: Float, width: Float): Float =
        thumbCenterX(fraction, width, inset, mirrored)

    /** The fraction under a finger at [x] on a track [width] px wide. */
    fun fractionAt(x: Float, width: Float): Float =
        fractionAt(x, width, inset, mirrored)
}

/** The [SliderGeometry] of the standard track in the current density and layout direction. */
@Composable
internal fun rememberSliderGeometry(): SliderGeometry {
    val density = LocalDensity.current
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(density, mirrored) {
        with(density) {
            val track = MetoSpacing.sliderTrackHeight.toPx()
            SliderGeometry(trackHeightPx = track, thumbHeightPx = thumbHeightIn(track), mirrored = mirrored)
        }
    }
}

/**
 * The resting thumb's height on a track [trackHeight] px tall: the track's height inside the
 * shared ring ([MetoBorder.width] on each side), so the thumb fills the track from ring to ring.
 */
internal fun Density.thumbHeightIn(trackHeight: Float): Float =
    (trackHeight - 2f * MetoBorder.width.toPx()).coerceAtLeast(0f)

/** Where [value] lies in [range] as a fraction of it, clamped to the range; 0 for an empty range. */
internal fun fractionOf(value: Float, range: ClosedFloatingPointRange<Float>): Float {
    val span = range.endInclusive - range.start
    if (span <= 0f) return 0f
    return ((value - range.start) / span).coerceIn(0f, 1f)
}

/** The value [fraction] of the way through [range]. The inverse of [fractionOf]. */
internal fun valueOf(fraction: Float, range: ClosedFloatingPointRange<Float>): Float =
    range.start + (range.endInclusive - range.start) * fraction.coerceIn(0f, 1f)

/** The resting thumb's size for a thumb [thumbHeight] px tall: a pill [THUMB_ASPECT] times as wide. */
internal fun thumbSizeFor(thumbHeight: Float): Size = Size(width = thumbHeight * THUMB_ASPECT, height = thumbHeight)

/**
 * The resting thumb's centre at either end of the range, in from the track's end, on a track
 * [trackHeight] px tall with a thumb [thumbHeight] px tall: the margin between the thumb's end
 * cap and the track's is the one above and below the thumb, so the two caps are concentric, as
 * the toggle's disc sits in its track.
 */
internal fun thumbInset(trackHeight: Float, thumbHeight: Float): Float =
    (trackHeight - thumbHeight) / 2f + thumbHeight * THUMB_ASPECT / 2f

/**
 * The thumb's centre for [fraction] on a track [width] px wide whose thumb rests [inset] px in from
 * either end ([thumbInset]), so the thumb never leaves the pill; [mirrored], the start is the
 * right end.
 */
internal fun thumbCenterX(fraction: Float, width: Float, inset: Float, mirrored: Boolean): Float {
    val x = inset + (width - 2f * inset).coerceAtLeast(0f) * fraction.coerceIn(0f, 1f)
    return if (mirrored) width - x else x
}

/** The fraction under a finger at [x]: the inverse of [thumbCenterX], clamped to the travel. */
internal fun fractionAt(x: Float, width: Float, inset: Float, mirrored: Boolean): Float {
    val travel = width - 2f * inset
    if (travel <= 0f) return 0f
    val along = if (mirrored) width - x else x
    return ((along - inset) / travel).coerceIn(0f, 1f)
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

/**
 * Width over height of the thumb, at rest and as the lens: a short pill lying along the track —
 * the toggle's unlit disc's proportions ([DISC_ASPECT]) — so the slider's thumb is the toggle's.
 */
internal const val THUMB_ASPECT = DISC_ASPECT

/** The lens' height as a share of the track's: well past the pill, so the glass is seen under a finger. */
internal const val LENS_HEIGHT_FRACTION = 1.75f

/** How close to its target the thumb's spring must come to rest: a ten-thousandth of the range. */
internal const val THUMB_SETTLE_THRESHOLD = 0.0001f

/** The travel over which the light comes on: about half a cap's width on a track of usual length. */
private const val BEAM_FADE_IN = 0.04f

/** One arrow key: a hundredth of the range, Material's keyboard step for an unstepped slider. */
private const val KEY_STEP = 0.01f

/** One page key: a tenth of the range. */
private const val KEY_PAGE = 0.1f
