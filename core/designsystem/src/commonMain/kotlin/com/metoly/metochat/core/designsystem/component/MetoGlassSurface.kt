@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill

/**
 * A glass container: Material 3 liquid glass (frosted blur where that cannot be drawn) over
 * whatever the nearest [LocalMetoBackdropState] backdrop draws behind it, in the theme surface
 * color. Without a backdrop it falls back to an opaque surface container, so it is always legible.
 *
 * Liquid glass follows [shape] when it is a [RoundedCornerShape] (the Material shapes are).
 *
 * @param tint A color laid over the glass, e.g. a light brand tint.
 * @param fullyBlurred Blurs the whole backdrop, more strongly, instead of keeping part of it
 *   sharp on small surfaces; for text over busy content.
 * @param useOverlayBackdrop Prefer [LocalMetoOverlayBackdropState] over [LocalMetoBackdropState],
 *   for surfaces presented in their own window such as modal bottom sheets — only those: a
 *   surface drawn inside the graph is part of that capture and cannot blur it (it would draw no
 *   glass at all).
 */
@Composable
public fun MetoGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    tint: Color? = null,
    fullyBlurred: Boolean = false,
    useOverlayBackdrop: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val overlayBackdrop = LocalMetoOverlayBackdropState.current
    val backdrop = if (useOverlayBackdrop) {
        overlayBackdrop ?: LocalMetoBackdropState.current
    } else {
        LocalMetoBackdropState.current
    }
    // Material shows a sheet or a dialog in a layer of its own, which finishes after the screen it
    // covers: on iOS that layer is still inside the same window, so the whole-screen capture the
    // shell provides encloses it. `ownLayer` tells glassFill to sample that capture anyway.
    val fill = glassFill(
        backdrop = backdrop,
        shape = shape as? RoundedCornerShape,
        opaqueColor = colors.surfaceContainerLow,
        tint = tint,
        fullyBlurred = fullyBlurred,
        ownLayer = useOverlayBackdrop && overlayBackdrop != null,
    )
    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(
            modifier = modifier
                .clip(shape)
                .then(fill.modifier),
        ) {
            content()
        }
    }
}
