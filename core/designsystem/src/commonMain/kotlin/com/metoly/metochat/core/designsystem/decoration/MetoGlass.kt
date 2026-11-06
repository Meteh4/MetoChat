@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.decoration

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeLogger
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials
import dev.chrisbanes.haze.glass.GlassDefaults
import dev.chrisbanes.haze.glass.GlassOptics
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.OpticalSizeValue
import dev.chrisbanes.haze.glass.RefractionProfile
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3

/**
 * Whether this device draws Haze Glass in full (refraction and blur). Glass needs runtime
 * shaders; without them its fallback would show the backdrop unblurred behind the content.
 */
internal expect val isGlassRenderingSupported: Boolean

private val glassLog = Logger.withTag("Glass")

/**
 * Haze's own diagnostic logging, which says for every glass surface what it sampled — the sources
 * it observed, whether they had capture demand, and why an effect drew nothing. Call it from a
 * **debug** build only (the iOS entry does, through `Platform.isDebugBinary`); a release build never
 * turns it on. It answers the one question a screenshot cannot: is the glass missing a backdrop, or
 * is the backdrop there and unsampled?
 */
public fun MetoGlassDiagnostics(enabled: Boolean) {
    HazeLogger.enabled = enabled
}

/**
 * Which captured sources a glass surface samples.
 *
 * [ownLayer] is for glass that is drawn in a layer of its own — a Material bottom sheet, a dialog,
 * a menu popup — and finishes after the screen it covers. Android gives those their own window, so
 * Haze's default [HazeSourceSelection.Behind] finds no source enclosing the effect and samples the
 * screen's capture. iOS has no separate windows: there the popup is *inside* the same window, the
 * capture the shell provides **is** one of its ancestors, and `Behind` treats an enclosing source as
 * the boundary to stop at — so the glass sampled nothing and the surface drew as if it had no
 * backdrop at all. Sampling every source of that state ([HazeSourceSelection.All]) is correct
 * there: the covering layer draws after the screen finished, so the capture no longer contains it.
 *
 * Glass that draws *within* the capture's own pass (a toast, a bar inside a screen) must keep
 * [HazeSourceSelection.Behind]: sampling the source it is drawing into would be the feedback loop
 * Haze refuses to draw.
 */
private fun glassSelection(base: HazeSourceSelection, ownLayer: Boolean): HazeSourceSelection =
    if (ownLayer) HazeSourceSelection.All else base

/** What a glass fill draws. */
internal enum class GlassKind {
    /** Haze Glass: refraction and blur, in the theme surface color. */
    Liquid,

    /** Frosted blur, where Liquid glass cannot be drawn. */
    Frosted,

    /** No backdrop to blur: an opaque color. */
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
 * Glass has no outline (no lit rim) unless [withRim] asks for one (decision 7 of ADR 0010).
 *
 * @param shape The surface outline, so refraction follows it. Clip with the same
 *   shape for the content.
 * @param containerColor The glass color (Material 3 container color; the frosted tint).
 * @param tint An extra tint laid over the glass (frosted glass is tinted with it composited over
 *   [containerColor]).
 * @param fullyBlurred Liquid glass keeps part of the backdrop sharp on small surfaces (Regular
 *   blends in only 65% blur below 64dp); `true` blurs all of it, more strongly, like frosted glass,
 *   while keeping the refraction. For glass with text over busy content.
 * @param interactionSource Pass the clickable's source to light the glass under the finger when
 *   touched; pair it with [glassPressScale].
 * @param sourceSelection Which captured sources the glass samples. The bottom bar excludes its own
 *   content layer, so its container never blurs the icons it holds.
 * @param withRim Keeps Glass's lit rim (a specular line over a dark edge). Only the bottom bar
 *   has one; frosted and opaque glass draw no rim either way.
 * @param litContent The glass covers a light its component draws itself and nothing else (the
 *   toggle's indicator, R-COMP-44), and must let it through as a light. Regular's deep blur would
 *   spread it into a dim smear, so the optics keep a shallow one ([LitContentOptics]) that softens
 *   the light without taking its body and bends it only near the rim. Regular's white point, which
 *   lifts a light theme's glass towards white and dims a dark theme's, is set to zero so the light
 *   keeps its color, and frosted glass wears its thinnest tint for the same reason. [fullyBlurred]
 *   wins over it, and the press response is unchanged.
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
    withRim: Boolean = false,
    sourceSelection: HazeSourceSelection = HazeSourceSelection.Behind,
    litContent: Boolean = false,
    ownLayer: Boolean = false,
): GlassFill = when {
    backdrop == null -> {
        // The failure that looks exactly like "the glass does not work": no backdrop, so the
        // surface is the opaque container color. Say so once per decision instead of guessing.
        remember(Unit) { glassLog.d { "Glass drawn opaque: no backdrop in scope" } }
        GlassFill(Modifier.background(opaqueColor), GlassKind.Opaque)
    }
    !isGlassRenderingSupported -> {
        val input = remember(backdrop, sourceSelection, ownLayer) {
            glassLog.d {
                "Glass frosted: ownLayer=$ownLayer selection=${glassSelection(sourceSelection, ownLayer)} state=${backdrop.hashCode()}"
            }
            HazeInput.Sources(backdrop.hazeState, selection = glassSelection(sourceSelection, ownLayer))
        }
        val frostedColor = tint?.compositeOver(containerColor) ?: containerColor
        val material = if (litContent) {
            HazeMaterials.ultraThin(containerColor = frostedColor)
        } else {
            HazeMaterials.thin(containerColor = frostedColor)
        }
        val style = remember(material) { material.then { blurRadius(FrostedBlurRadius) } }
        GlassFill(modifier = Modifier.hazeBlur(input = input, style = style), kind = GlassKind.Frosted)
    }
    else -> {
        val input = remember(backdrop, sourceSelection, ownLayer) {
            glassLog.d {
                "Glass liquid: ownLayer=$ownLayer selection=${glassSelection(sourceSelection, ownLayer)} state=${backdrop.hashCode()}"
            }
            HazeInput.Sources(backdrop.hazeState, selection = glassSelection(sourceSelection, ownLayer))
        }
        val material = GlassStyle.regular.material3(containerColor = containerColor, tint = tint)
        val isInteractive = interactionSource != null
        val style = remember(material, shape, isInteractive, fullyBlurred, withRim, litContent) {
            material.then {
                if (!withRim) {
                    // No outline: Glass's rim is a specular line plus a dark edge along the shape.
                    specularIntensity(0f)
                    edgeShadow(Color.Transparent)
                }
                if (shape != null) shape(shape)
                when {
                    fullyBlurred -> optics(FullyBlurredOptics)
                    // A light behind the glass keeps its body: a shallow blur, bent at the rim only.
                    litContent -> optics(LitContentOptics)
                }
                // A light behind the glass keeps its color: Regular's white point would lift it
                // towards white in a light theme and dim it in a dark one.
                if (litContent) whitePoint(LIT_CONTENT_WHITE_POINT)
                if (isInteractive) {
                    // iOS interactive glass: light gathers under the finger and the lens deepens.
                    // The growth comes from glassPressScale (Glass only scales down).
                    interactionLightRadiusFraction(PRESS_LIGHT_RADIUS_FRACTION)
                    pressed {
                        lightingIntensity(PRESSED_LIGHTING)
                        refractionMultiplier(PRESSED_REFRACTION)
                        whitePointDelta(PRESSED_WHITE_POINT_DELTA)
                    }
                }
            }
        }
        GlassFill(
            modifier = Modifier.hazeGlass(input = input, style = style, interactionSource = interactionSource),
            kind = GlassKind.Liquid,
        )
    }
}

/**
 * The clear liquid-glass lens that marks the selected tab of a tab bar (the iOS 26 tab bar
 * "lens"): `GlassStyle.clear`, refracting [backdrop] at its edges. It lights up and deepens under
 * the finger through [interactionSource]. `null` where liquid glass cannot be drawn (no backdrop,
 * Android below 13); the caller then draws a plain translucent lens.
 *
 * The same lens comes up over a small control while it is pressed (`MetoPressLens`, R-COMP-45);
 * there it wears a [tint] — a color laid behind what it refracts — because a 24dp control gives
 * it little to refract and the lens needs a body of its own to be seen swelling.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
internal fun glassLens(
    backdrop: MetoBackdropState?,
    interactionSource: InteractionSource,
    opacity: Float = 1f,
    tint: Color = Color.Transparent,
): Modifier? {
    if (backdrop == null || !isGlassRenderingSupported) return null
    // Backdrop input: the lens refracts what is already drawn beneath it, the bar's frosted layer
    // and tint included, so the bar stays in the stack instead of being bypassed.
    val input = remember(backdrop) { HazeInput.Backdrop(backdrop.hazeState) }
    // Haze applies the style's alpha to the whole glass, so the lens can fade in and out with it.
    val style = remember(opacity, tint) {
        var style = TabLensStyle
        if (tint.alpha > 0f) style = style then GlassStyle { backgroundColor(tint) }
        if (opacity < 1f) style = style then GlassStyle { alpha(opacity.coerceIn(0f, 1f)) }
        style
    }
    return Modifier.hazeGlass(input = input, style = style, interactionSource = interactionSource)
}

/** The tab bar lens: clear glass with the same interactive response as other glass controls. */
@OptIn(ExperimentalHazeApi::class)
private val TabLensStyle: GlassStyle = GlassStyle.clear then GlassStyle {
    shape(CircleShape)
    // No rim artifacts: the lens' outer ring is drawn by the glass rim and its edge shadow, so both
    // are off. The refraction itself stays.
    specularIntensity(0f)
    edgeShadow(Color.Transparent)
    // Depth 0 removes the diffusion layer that Clear applies everywhere, so the center stays sharp.
    // The surface profile refracts near the rim only; the fold below inverts it there.
    optics(
        refractionStrength = 0.75f,
        refractionHeightFraction = 0.75f,
        refractionDisplacement = 12.dp,
        depth = 1f,
        blurRadius = 0.dp,
        refractionDetailIntensity = 1f,
        refractionProfile = RefractionProfile.Edge(16.dp),
        // Inverted edge fold: the rim samples the content outside the lens, so it bends the area
        // behind the bar rather than magnifying the lens' own content.
    )
    // No interaction lighting: the lens does not show a light spot under the finger. It still
    // deepens its refraction and white point while pressed.
    pressed {
        refractionMultiplier(PRESSED_REFRACTION)
        whitePointDelta(PRESSED_WHITE_POINT_DELTA)
    }
}

/**
 * Regular's optics (refraction included) with the whole backdrop blurred at every size, as iOS
 * does for glass that holds text over busy content. 22.5dp: 10% under the 25dp Regular gives large
 * panels, which looked too frosted on the small message field and menu pills.
 */
@OptIn(ExperimentalHazeApi::class)
private val FullyBlurredOptics: GlassOptics = GlassDefaults.optics.copy(
    depth = OpticalSizeValue.Fixed(1f),
    blurRadius = OpticalSizeValue.Fixed(22.5.dp),
)

/** The lit-content optics' values, declared before the optics that read them. */
private const val LIT_CONTENT_DEPTH = 0.6f
private val LitContentBlurRadius = 8.dp
private val LitContentRefractionEdge = 12.dp

/**
 * Regular's optics for glass over a component's own light (`litContent`). Regular's blur (20dp, 65%
 * deep on a small surface) spreads a light the size of the toggle's into a dim smear; a blur of 8dp at
 * 60% depth softens its edge and casts its glow while the hot body stays where it is. Refraction
 * decays over 12dp from the rim — a third of the toggle track's height, the proportion the tab bar's
 * lens uses — so the light bends along the pill's ends and is left alone in the middle.
 */
@OptIn(ExperimentalHazeApi::class)
private val LitContentOptics: GlassOptics = GlassDefaults.optics.copy(
    depth = OpticalSizeValue.Fixed(LIT_CONTENT_DEPTH),
    blurRadius = OpticalSizeValue.Fixed(LitContentBlurRadius),
    refractionProfile = RefractionProfile.Edge(LitContentRefractionEdge),
)

/** Frosted glass (Android below 13): 10% under the 24dp of `HazeMaterials.thin`. */
private val FrostedBlurRadius = 21.6.dp

/**
 * How much a pressed glass control grows: like iOS interactive glass, it swells under the finger
 * and springs back with a little bounce. Read it in a `graphicsLayer`.
 */
@Composable
internal fun glassPressScale(interactionSource: InteractionSource, pressedScale: Float = PRESSED_SCALE): State<Float> {
    val isPressed by interactionSource.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "glassPress",
    )
}

private const val PRESS_LIGHT_RADIUS_FRACTION = 1.2f
private const val PRESSED_LIGHTING = 1f
private const val PRESSED_REFRACTION = 1.08f
private const val PRESSED_WHITE_POINT_DELTA = 0.04f
private const val PRESSED_SCALE = 1.06f

/** No white-point shift over a component's own light (`litContent`): the light's color is the point. */
private const val LIT_CONTENT_WHITE_POINT = 0f
