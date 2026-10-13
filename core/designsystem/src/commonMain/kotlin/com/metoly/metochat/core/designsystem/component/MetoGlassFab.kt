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
 * A floating action button made of glass — by default the very glass of the chat message field
 * ([MetoMessageField] → [MetoGlassSurface]): untinted, in the theme surface colour, with the whole
 * backdrop fully blurred and no rim of its own. Pass [containerColor] to tint it instead.
 *
 * The button blurs the nearest [LocalMetoBackdropState]; without one it falls back to a flat fill
 * in [containerColor]. It swells and lights up under the finger while the content under it shows
 * through, blurred.
 *
 * **Nothing is painted over that glass**, so it reads exactly as the message field's does. The
 * shared radial light (`MetoAmbientGlow.kt`, not re-drawn here) therefore sits *behind* the glass
 * and shows through it, clipped to the button's shape: the light stays inside the button and never
 * spills onto the content around it. Only where there is no glass to show through — the opaque
 * fallback — is it painted over the flat fill, as that fill is all there is. The light is fed by the
 * shared `ambientLightBrush` and strengthens under the finger; its colour is [containerColor], or
 * [contentColor] on untinted glass (a transparent or surface-coloured lens has no colour of its
 * own), lifted towards white so it reads as light on every treatment.
 *
 * Like the selection controls, the button is ringed with a 2dp light-grey border
 * (`outlineVariant`, `MetoSpacing.xxs`) in every rendering mode — liquid, frosted and opaque alike
 * — drawn over the glass. That border is the button's only outline: the glass draws no rim of its
 * own (`withRim = false`).
 *
 * @param size The button diameter; defaults to a compact touch target.
 * @param shape A rounded square by default; liquid glass follows it when it is a
 *   [RoundedCornerShape] (`CircleShape` is one).
 * @param containerColor The glass colour: the theme surface colour by default (the message field's
 *   untinted glass), a container colour to tint it, or [Color.Transparent] for a colorless lens.
 * @param fullyBlurred Blurs the whole backdrop instead of leaving part of it sharp. `true` by
 *   default, as in the message field: liquid glass under-blurs a button this small.
 */
@Composable
public fun MetoGlassFab(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.medium,
    size: Dp = FabSize,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(containerColor),
    fullyBlurred: Boolean = true,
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

    // The radial light, placed by the fill kind: behind glass, over a flat opaque fill.
    val radialLight = Modifier.drawBehind {
        drawRadialLight(color = lightColor, radius = this.size.minDimension, intensity = glowStrength)
    }
    val isOpaque = fill.kind == GlassKind.Opaque

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .size(size)
                .graphicsLayer {
                    scaleX = pressScale.value
                    scaleY = pressScale.value
                }
                .clip(shape)
                .then(if (isOpaque) Modifier else radialLight)
                .then(fill.modifier)
                .then(if (isOpaque) radialLight else Modifier)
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
