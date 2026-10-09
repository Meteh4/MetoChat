package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.border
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
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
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
 */
@Composable
public fun MetoGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    tint: Color? = null,
    fullyBlurred: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fill = glassFill(
        backdrop = LocalMetoBackdropState.current,
        shape = shape as? RoundedCornerShape,
        opaqueColor = colors.surfaceContainerLow,
        tint = tint,
        fullyBlurred = fullyBlurred,
    )
    // Liquid glass draws its own lit rim.
    val rim = if (fill.kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = Dp.Hairline, color = colors.outlineVariant, shape = shape)
    }

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(
            modifier = modifier
                .clip(shape)
                .then(fill.modifier)
                .then(rim),
        ) {
            content()
        }
    }
}
