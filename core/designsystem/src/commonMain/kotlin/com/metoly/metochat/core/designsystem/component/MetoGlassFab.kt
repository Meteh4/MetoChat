package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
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
 * A floating action button made of interactive glass. [containerColor] tints the glass, or can be
 * transparent for an untinted lens. It swells and lights up under the finger while the content under
 * it shows through, blurred. It blurs the nearest [LocalMetoBackdropState]; without one it uses the
 * container color as a flat fill.
 *
 * Over the glass sits the same radial light as the selection controls' backlight
 * (`MetoAmbientGlow.kt`, shared, not re-drawn here): a soft halo behind the button and a
 * radial wash of light over the glass, both fed by the shared `ambientLightBrush`, and
 * both swelling with the press. The light colour is [containerColor], or [contentColor]
 * for a transparent lens, lifted towards white so it reads as light on every tint.
 *
 * @param size The button diameter; defaults to a compact touch target.
 * @param shape A rounded square by default; liquid glass follows it when it is a
 *   [RoundedCornerShape] (`CircleShape` is one).
 * @param containerColor The glass tint, or [Color.Transparent] for a colorless glass treatment.
 */
@Composable
public fun MetoGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    size: Dp = FabSize,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = contentColorFor(containerColor),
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
        tint = if (containerColor == Color.Transparent) null else containerColor.copy(alpha = GLASS_TINT_ALPHA),
        interactionSource = interactionSource,
        withRim = true,
    )
    val outline = Modifier.metoGlassOutline(fill.kind, MaterialTheme.colorScheme.onSurface, shape)
    val pressScale = glassPressScale(interactionSource, pressedScale = FAB_PRESSED_SCALE)

    val tintColor = if (containerColor == Color.Transparent) contentColor else containerColor
    val lightColor = lerp(tintColor, Color.White, LIGHT_TINT_FRACTION)

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(size)
                // The backlight halo behind the glass; not clipped, so it spills onto the
                // content around the button like the selection controls' ambient light.
                .drawBehind { drawAmbientLight(color = lightColor, radius = this.size.minDimension / 2f, progress = glowStrength) }
                .graphicsLayer {
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(shape)
                .then(fill.modifier)
                // The radial light wash over the glass itself, clipped to the shape.
                .drawBehind { drawRadialLight(color = lightColor, radius = this.size.minDimension, intensity = glowStrength) }
                .then(outline)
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

private const val GLASS_TINT_ALPHA = 0.6f

/** How far the light colour is lifted towards white, so the wash reads as light, not tint. */
private const val LIGHT_TINT_FRACTION = 0.55f

/** Strength of the radial light at rest and under the finger (halo + wash together). */
private const val GLOW_IDLE_STRENGTH = 0.55f
private const val GLOW_PRESSED_STRENGTH = 1f

/** Small controls swell more, as on iOS. */
private const val FAB_PRESSED_SCALE = 1.12f
private val FabSize = MetoSpacing.touchTarget
