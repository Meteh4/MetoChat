package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState

/**
 * The lit glass of a circular selection control ([MetoCheckbox], [MetoRadioButton]): the lamp a
 * selected control lights inside its ring, and the glass over it — the glass toggle's language
 * (R-COMP-44, ADR 0015) in a disc. Emits two layers into the control's box, in this order:
 *
 * 1. **The lamp**, behind the glass: the shared [lampBrush] — a hot source in the core colour,
 *    falling off into the glow colour — at the opacity [lit] gives, captured as the control's own
 *    backdrop. It is a light at the **centre** of the disc, not a fill: solid over about the
 *    middle half of the diameter (a quarter of the disc, where the mark or dot sits) and fading
 *    out before the ring ([LAMP_RADIUS_FRACTION]), so the page stays visible through the glass
 *    around it. A disc filled edge to edge gave the glass nothing to work on; the glass shows in
 *    the falloff it softens and in the page it bends in at the rim.
 * 2. **The glass**, over the lamp: lit-content glass (`glassFill(litContent = true)`) with a
 *    **transparent** container, so it is nothing but what it refracts — over the lamp a lens of
 *    light, over nothing at all nothing at all.
 *
 * Because the glass has no body of its own, an unselected control shows no glass effect, only its
 * ring, and the glass arrives *with* the light as the lamp comes on. Nothing here is even composed
 * while the control is out ([lit] at 0): an unselected control in a long list costs no captured
 * layer and no glass effect. The flip is a `derivedStateOf`, so the lamp appears on the first
 * lit frame and leaves on the last without recomposing in between (R-MOT-4).
 *
 * The control draws its ring, its pressed wash and its mark or dot *after* these layers, as the
 * glass's content (R-COMP-21); none of them belongs behind the glass.
 *
 * @param lit How lit the control is, 0..1, read in the draw phase only: the selection progress.
 * @param coreColor The lamp's hot body — the control's selected colour.
 * @param glowColor The colour the lamp falls off into as it fades out towards the ring.
 * @param interactionSource The control's press source, so the glass lights under the finger.
 */
@Composable
internal fun BoxScope.LitGlassDisc(
    lit: () -> Float,
    coreColor: Color,
    glowColor: Color,
    interactionSource: InteractionSource,
) {
    val currentLit by rememberUpdatedState(lit)
    val isLit by remember { derivedStateOf { currentLit() > 0f } }
    if (!isLit) return
    val backdrop = rememberMetoBackdropState()
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = Color.Transparent,
        containerColor = Color.Transparent,
        interactionSource = interactionSource,
        litContent = true,
    )
    // 1. The lamp at the centre of the disc, captured as the glass's backdrop (R-COMP-21: clipped).
    Box(
        modifier = Modifier
            .matchParentSize()
            .metoBackdropSource(backdrop)
            .clip(CircleShape)
            .drawWithCache {
                // The brush depends on colour and size only; the light's strength is read in the
                // draw below, so a frame of the selection animation redraws a cached brush.
                val radius = size.minDimension / 2f * LAMP_RADIUS_FRACTION
                val lampCenter = size.center
                val brush = lampBrush(coreColor = coreColor, glowColor = glowColor, radius = radius, center = lampCenter)
                onDrawBehind {
                    drawCircle(brush = brush, radius = radius, center = lampCenter, alpha = lit().coerceIn(0f, 1f))
                }
            },
    )
    // 2. The glass over the lamp, clipped to the disc as the lamp is.
    Box(modifier = Modifier.matchParentSize().clip(CircleShape).then(fill.modifier))
}

/**
 * The lamp's reach as a fraction of the disc radius: the shared lamp is solid to 65% of its
 * reach and fades out over the rest, so at 0.8 the light is solid over the middle half of the
 * diameter — a quarter of the disc, under the mark or dot — and gone a little before the ring,
 * leaving a clear margin of glass the page shows through.
 */
private const val LAMP_RADIUS_FRACTION = 0.8f
