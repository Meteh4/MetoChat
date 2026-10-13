package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * A floating action button made of interactive glass. [containerColor] is the glass colour, as in
 * every other glass surface: the theme surface colour for untinted glass (what the message field
 * uses), a container colour to tint it, or transparent for a colorless lens. It swells and lights
 * up under the finger while the content under it shows through, blurred. It blurs the nearest [LocalMetoBackdropState]; without one it uses the
 * container color as a flat fill.
 *
 * Over the glass sits the same radial light as the selection controls' light
 * (`MetoAmbientGlow.kt`, shared, not re-drawn here): a radial wash of light over the
 * glass, clipped to the button's shape — the light stays inside the button and never
 * spills onto the content around it. It is fed by the shared `ambientLightBrush` and
 * strengthens under the finger. The light colour is [containerColor], or [contentColor] on
 * untinted glass (a transparent or surface-coloured lens has no colour of its own, so the
 * light takes the button's accent), lifted towards white so it reads as light on every tint.
 *
 * Like the selection controls, the button is ringed with a 2dp light-grey border
 * (`outlineVariant`, `MetoSpacing.xxs`) in every rendering mode — liquid, frosted and
 * opaque alike — drawn over the glass and the light wash. That border is the button's
 * only outline: the glass draws no rim of its own (`withRim = false`).
 *
 * @param size The button diameter; defaults to a compact touch target.
 * @param shape A rounded square by default; liquid glass follows it when it is a
 *   [RoundedCornerShape] (`CircleShape` is one).
 * @param containerColor The glass colour: tinted, the surface colour for untinted glass, or
 *   [Color.Transparent] for a colorless glass treatment.
 * @param fullyBlurred Blurs the whole backdrop instead of leaving part of it sharp, like the
 *   message field's glass: for floating controls over busy scrolling content.
 */
@Composable
public fun MetoGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    size: Dp = FabSize,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = contentColorFor(containerColor),
    fullyBlurred: Boolean = false,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val glowStrength by animateFloatAsState(
        targetValue = if (isPressed) GLOW_PRESSED_STRENGTH else GLOW_IDLE_STRENGTH,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec<Float>(),
        label = "metoGlassFabGlow",
    )
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = shape as? RoundedCornerShape,
        opaqueColor = containerColor,
        containerColor = containerColor,
        // No extra tint layer: the glass colour comes from containerColor alone, exactly as
        // glassFill fills every other glass surface (message field, glass icon buttons).
        fullyBlurred = fullyBlurred,
        interactionSource = interactionSource,
        // No glass rim: the 2dp light-grey border below is the only outline.
        withRim = false,
    )
    val pressScale = glassPressScale(interactionSource, pressedScale = FAB_PRESSED_SCALE)

    // Untinted glass (transparent, or the surface colour like the message field) has no colour
    // of its own: the radial light then takes the content colour, so it stays visible on it.
    val isUntinted = containerColor == Color.Transparent || containerColor == MaterialTheme.colorScheme.surface
    val lightColor = lerp(if (isUntinted) contentColor else containerColor, Color.White, LIGHT_TINT_FRACTION)

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(size)
                .graphicsLayer {
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(shape)
                .then(fill.modifier)
                // The radial light wash over the glass itself, clipped to the shape.
                .drawBehind { drawRadialLight(color = lightColor, radius = this.size.minDimension, intensity = glowStrength) }
                // The 2dp light-grey border, as on the selection controls.
                .border(width = MetoSpacing.xxs, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = BORDER_ALPHA), shape = shape)
                .clickable(
                    interactionSource = interactionSource,
                    // Liquid glass answers a press itself: light under the finger, and it swells.
                    indication = if (fill.kind == GlassKind.Liquid) null else LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/** Alpha of the 2dp light-grey border, so it sits on busy content instead of stamping over it. */
private const val BORDER_ALPHA = 0.31f

/** How far the light colour is lifted towards white, so the wash reads as light, not tint. */
private const val LIGHT_TINT_FRACTION = 0.55f

/** Strength of the radial light wash at rest and under the finger. */
private const val GLOW_IDLE_STRENGTH = 0.55f
private const val GLOW_PRESSED_STRENGTH = 1f

/** Small controls swell more, as on iOS. */
private const val FAB_PRESSED_SCALE = 1.12f
private val FabSize = MetoSpacing.touchTarget
