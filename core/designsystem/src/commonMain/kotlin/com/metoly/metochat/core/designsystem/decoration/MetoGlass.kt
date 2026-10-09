package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.glass.GlassDefaults
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.GlassTransformTarget
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3

/**
 * Whether this device draws Haze Glass in full (refraction and blur). Glass needs runtime
 * shaders; without them its fallback would show the backdrop unblurred behind the content.
 */
internal expect val isGlassRenderingSupported: Boolean

/** What a glass fill draws. */
internal enum class GlassKind {
    /** Haze Glass: refraction, blur and its own lit rim, in the theme surface color. */
    Liquid,

    /** Frosted blur, where Liquid glass cannot be drawn. Callers add their own rim. */
    Frosted,

    /** No backdrop to blur: an opaque color. Callers add their own rim. */
    Opaque,
}

@Immutable
internal class GlassFill(val modifier: Modifier, val kind: GlassKind)

/**
 * The one way design-system components fill a glass surface.
 *
 * With a [backdrop], it is Material 3 liquid glass (`haze-glass-material3`:
 * `GlassStyle.regular.material3()`) wherever runtime shaders exist, and frosted blur elsewhere
 * (Android below 13), so text over it stays legible everywhere. Without a backdrop it is
 * [opaqueColor].
 *
 * @param shape The surface outline, so refraction and the rim follow it. Clip with the same
 *   shape for the content.
 * @param containerColor The glass color (Material 3 container color; the frosted tint).
 * @param tint An extra tint laid over the glass (frosted glass is tinted with it composited over
 *   [containerColor]).
 * @param fullyBlurred Liquid glass keeps part of the backdrop sharp on small surfaces (Regular
 *   blends in only 65% blur below 64dp); `true` blurs all of it, more strongly, like frosted glass,
 *   while keeping the refraction and the lit rim. For glass with text over busy content.
 * @param interactionSource Pass the clickable's source to light and press the glass when touched.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun glassFill(
    backdrop: MetoBackdropState?,
    shape: RoundedCornerShape?,
    opaqueColor: Color,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    tint: Color? = null,
    fullyBlurred: Boolean = false,
    interactionSource: InteractionSource? = null,
): GlassFill = when {
    backdrop == null -> GlassFill(Modifier.background(opaqueColor), GlassKind.Opaque)
    !isGlassRenderingSupported -> {
        val input = remember(backdrop) { HazeInput.Sources(backdrop.hazeState) }
        GlassFill(
            modifier = Modifier.hazeBlur(input = input, style = HazeMaterials.thin(containerColor = tint?.compositeOver(containerColor) ?: containerColor)),
            kind = GlassKind.Frosted,
        )
    }
    else -> {
        val input = remember(backdrop) { HazeInput.Sources(backdrop.hazeState) }
        val material = GlassStyle.regular.material3(containerColor = containerColor, tint = tint)
        val isInteractive = interactionSource != null
        val style = remember(material, shape, isInteractive, fullyBlurred) {
            material.then {
                if (shape != null) shape(shape)
                if (fullyBlurred) optics(FullyBlurredOptics)
                if (isInteractive) {
                    pressed {
                        lightingIntensity(PRESSED_LIGHTING)
                        scale(PRESSED_SCALE)
                    }
                }
            }
        }
        GlassFill(
            modifier = Modifier.hazeGlass(
                input = input,
                style = style,
                interactionSource = interactionSource,
                interactionTransformTarget = GlassTransformTarget.MaterialAndContent,
            ),
            kind = GlassKind.Liquid,
        )
    }
}

/** Regular's optics (refraction included), with the whole backdrop blurred at every size. */
@OptIn(ExperimentalHazeApi::class)
private val FullyBlurredOptics: GlassOptics = GlassDefaults.optics.copy(
    depth = OpticalSizeValue.Fixed(1f),
    blurRadius = OpticalSizeValue.Fixed(28.dp),
)

private const val PRESSED_LIGHTING = 1f
private const val PRESSED_SCALE = 0.97f
