@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.util.lerp
import com.metoly.metochat.core.designsystem.decoration.MetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.isGlassRenderingSupported
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.theme.MetoBorder
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.roundToInt

/**
 * The app's slider: a value chosen along a glass track, in place of Material 3's `Slider`
 * (R-COMP-51, ADR 0026). The track is the toggle's pill at a slider's length — the tab bar's glass
 * family (`glassFill`, untinted theme surface, no rim of its own) ringed by the shared [MetoBorder],
 * at Material's track height. Behind the glass, the part of the track the thumb has covered is a
 * **light** the slider draws itself and refracts through its own glass (R-COMP-44's construction):
 * a beam from the track's start to the thumb, hottest at the thumb and fading towards the glow
 * colour behind it, so progress reads as lit rather than painted.
 *
 * The **thumb** is a solid pill inside the track — the toggle's unlit disc, lying along the track
 * and filling its whole height, edged outside by the ring — drawn over the glass as its content. When a finger touches
 * the track the thumb becomes glass: the tab bar's lens grows out of the pill, in the pill's own
 * proportions, to past the track while the pill dissolves into it ([SliderThumbLens], R-COMP-45),
 * stays as long as the finger does, and shrinks back into the pill when it lifts; a quick tap
 * still sees the whole motion. Meanwhile, the thumb goes where the finger is: a tap sends it
 * gliding there on the motion scheme's spatial spring, a drag — or a finger that rests on the
 * track for a long press — takes it to the finger the same way and then carries it 1:1, and a
 * value set from outside — a player's position, a reset — sends it there on the same spring,
 * which smooths a value that ticks into one continuous glide ([MetoSliderMotion]). The thumb
 * never jumps and never steps.
 *
 * The value is the caller's (R-COMP-15): [onValueChange] reports every value the finger or a key
 * chooses, [onValueChangeFinished] follows the last of a touch or a key press, and the thumb
 * follows [value] — a caller that keeps its value keeps the thumb. A keyboard moves it too
 * (`metoSliderKeys`); a screen reader reads and sets it through range semantics. Disabled, the
 * slider mutes its light and thumb and answers nothing.
 *
 * Differences from Material's `Slider` (R-COMP-37): there are no `steps` and no value label, since
 * no screen asks for them (R-COMP-14); the thumb is a pill inside the track; value changes are
 * animated instead of jumping. The size is Material's: the track fills the width it is given, the
 * touch target is [MetoSpacing.touchTarget] high.
 *
 * @param value The current value, within [valueRange]; a value outside it shows at the nearer end.
 * @param onValueChange Called with every new value as the finger or a key moves the thumb.
 * @param valueRange The values the ends of the track stand for.
 * @param onValueChangeFinished Called once a touch or a key press that changed the value is over;
 *   where a change is expensive (a seek), act here rather than on every [onValueChange].
 * @param colors The light's, glow's and thumb's colours; see [MetoSliderDefaults.colors].
 * @param interactionSource Pass one to observe or drive the slider's presses (R-COMP-17).
 */
@Composable
public fun MetoSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onValueChangeFinished: (() -> Unit)? = null,
    colors: MetoSliderColors = MetoSliderDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val fraction = fractionOf(value, valueRange)
    // One place (R-COMP-25): the thumb's fraction drives the beam's reach, the pill and the lens alike.
    val motion = rememberMetoSliderMotion(fraction)
    val restFraction = rememberUpdatedState(fraction)
    LaunchedEffect(motion) {
        // The value is the caller's: whenever it changes — after a touch, a key, or from outside —
        // the thumb springs to it, from wherever it is and with the velocity it has. One collector
        // for the slider's life: a player's position ticking every frame retargets the spring and
        // never restarts this effect, so the motion stays continuous.
        snapshotFlow { restFraction.value }.collect { motion.settleTo(it) }
    }
    val geometry = rememberSliderGeometry()
    val swell = rememberPressLensSwell(source, active = enabled)
    val report = rememberUpdatedState<(Float) -> Unit> { chosen ->
        val next = valueOf(chosen, valueRange)
        if (next != value) onValueChange(next)
    }
    val finished = rememberUpdatedState<() -> Unit> { onValueChangeFinished?.invoke() }
    val haptics = rememberMetoHaptics()
    // The track's own backdrop: the lens over the thumb refracts the track and nothing else, so it
    // works wherever the slider is placed and never samples the page (R-COMP-42).
    val trackBackdrop = rememberMetoBackdropState()

    Box(
        modifier = modifier
            .defaultMinSize(minHeight = MetoSpacing.touchTarget)
            .sliderSemantics(value, valueRange, enabled, onValueChange, onValueChangeFinished)
            .metoSliderKeys(enabled, geometry.mirrored, restFraction, report, finished)
            .focusable(enabled, source)
            .metoSliderGestures(enabled, motion, geometry, source, report, finished, restFraction, haptics),
        contentAlignment = Alignment.Center,
    ) {
        SliderTrack(motion, swell, colors, enabled, trackBackdrop)
        SliderThumbLens(motion, swell, geometry, source, trackBackdrop, colors.coreColorFor(enabled))
    }
}

/**
 * The track: the light, the glass over it and the resting thumb over the glass, captured together
 * as [backdrop] for the lens. The light has a backdrop of its own, holding it and nothing else, so
 * the glass refracts it with or without a backdrop of the screen's (R-COMP-42, R-COMP-44).
 */
@Composable
private fun SliderTrack(
    motion: MetoSliderMotion,
    swell: State<Float>,
    colors: MetoSliderColors,
    enabled: Boolean,
    backdrop: MetoBackdropState,
) {
    val lightBackdrop = rememberMetoBackdropState()
    val fill = glassFill(
        backdrop = lightBackdrop,
        shape = TrackShape,
        opaqueColor = MaterialTheme.colorScheme.surfaceContainerLow,
        containerColor = MaterialTheme.colorScheme.surface,
        // No glass rim: the shared light-grey border below is the track's only outline.
        withRim = false,
        litContent = true,
    )
    // Where liquid glass cannot be drawn the lens is only a faint tinted pill, so the thumb stays.
    val dissolves = isGlassRenderingSupported
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(MetoSpacing.sliderTrackHeight)
            .metoBackdropSource(backdrop),
    ) {
        // 1. The light: drawn first and captured as the glass's backdrop, clipped to the pill so
        //    it never leaves it (R-COMP-21). Rebuilt only while the thumb moves (R-COMP-31).
        Box(
            modifier = Modifier
                .matchParentSize()
                .metoBackdropSource(lightBackdrop)
                .clip(TrackShape)
                .drawWithCache {
                    val light = sliderLight(motion, colors, enabled)
                    onDrawBehind { drawSliderBeam(light) }
                },
        )
        // 2. The glass over the light.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(TrackShape)
                .then(fill.modifier),
        )
        // 3. The thumb over the glass — the glass's content — dissolving into the lens as it grows,
        //    clipped to the pill.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(TrackShape)
                .drawWithCache {
                    val light = sliderLight(motion, colors, enabled)
                    onDrawBehind { drawSliderThumb(light, alpha = if (dissolves) 1f - swell.value else 1f) }
                },
        )
        // 4. The shared ring drawn outside the track pill so it never narrows the track or thumb.
        val borderColor = MetoBorder.color
        Box(
            modifier = Modifier.matchParentSize().drawWithCache {
                val borderWidthPx = MetoBorder.width.toPx()
                onDrawBehind { drawSliderBorder(borderWidthPx, borderColor) }
            },
        )
    }
}

/**
 * The thumb's lens: the press lens of the selection controls ([MetoPressLens]'s swell and glass,
 * R-COMP-45) laid out over the thumb's place rather than over a control's centre, in the thumb's
 * pill shape. It grows out of the resting pill's size to [LENS_HEIGHT_FRACTION] of the track's
 * height, keeping the pill's proportions, while the pill under it dissolves, so the thumb turns
 * into glass rather than being covered by it; it refracts the track alone, through [backdrop], and
 * is laid out at its size, not scaled, so what it bends is not shown twice. Nothing of it is
 * composed while the swell is 0, so a resting slider composes one glass.
 */
@Composable
private fun BoxScope.SliderThumbLens(
    motion: MetoSliderMotion,
    swell: State<Float>,
    geometry: SliderGeometry,
    interactionSource: InteractionSource,
    backdrop: MetoBackdropState,
    color: Color,
) {
    val composed by remember(swell) { derivedStateOf { swell.value > 0f } }
    if (!composed) return

    Box(
        modifier = Modifier
            .matchParentSize()
            .atThumb(motion, swell, geometry)
            .then(pressLensGlass(backdrop, interactionSource, color)),
    )
}

/**
 * Lays the lens out as a pill at the thumb's place — [THUMB_ASPECT] times as wide as it is tall,
 * the resting thumb's height at a swell of 0 and the lens' at 1 — centred on the track's middle
 * line. Place and swell are read here, in the layout phase (R-COMP-26); the reported size is the
 * slider's, so the parent is never measured again.
 */
private fun Modifier.atThumb(motion: MetoSliderMotion, swell: State<Float>, geometry: SliderGeometry): Modifier =
    layout { measurable, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val lensHeight = lerp(
            geometry.thumbHeightPx,
            geometry.trackHeightPx * LENS_HEIGHT_FRACTION,
            swell.value.coerceIn(0f, 1f),
        )
        val lensWidth = (lensHeight * THUMB_ASPECT).roundToInt()
        val placeable = measurable.measure(Constraints.fixed(lensWidth, lensHeight.roundToInt()))
        val centerX = geometry.thumbCenterX(motion.fraction, width.toFloat())
        layout(width, height) {
            placeable.place(
                x = (centerX - lensWidth / 2f).roundToInt(),
                y = (height - placeable.height) / 2,
            )
        }
    }

/**
 * Range semantics (R-COMP-28): the value, its range and a `setProgress` action a screen reader
 * drives, which reports through the same callbacks as a touch. Disabled, it is announced as such.
 */
private fun Modifier.sliderSemantics(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)?,
): Modifier = semantics {
    if (!enabled) disabled()
    setProgress { target ->
        val next = target.coerceIn(valueRange.start, valueRange.endInclusive)
        if (next == value) {
            false
        } else {
            onValueChange(next)
            onValueChangeFinished?.invoke()
            true
        }
    }
}.progressSemantics(value, valueRange)

/** The [SliderLight] of this draw cache's track at the thumb's current place. */
private fun CacheDrawScope.sliderLight(motion: MetoSliderMotion, colors: MetoSliderColors, enabled: Boolean) =
    SliderLight(
        fraction = motion.fraction,
        trackWidth = size.width,
        trackHeight = size.height,
        thumbHeight = size.height,
        mirrored = layoutDirection == LayoutDirection.Rtl,
        colors = colors,
        enabled = enabled,
    )

/** The track: a pill, so liquid glass, the light and the thumb all follow one round shape. */
private val TrackShape: RoundedCornerShape = CircleShape
