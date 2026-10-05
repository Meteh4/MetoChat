package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.blur.materials.HazeMaterials

/**
 * A frosted-glass container. It blurs whatever the nearest [LocalMetoBackdropState] backdrop
 * draws behind it and tints it with the theme surface color. Without a backdrop it falls back to
 * an opaque surface container, so it is always legible.
 */
@Composable
public fun MetoGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.large,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val backdrop = LocalMetoBackdropState.current
    val fill = if (backdrop != null) {
        val input = remember(backdrop) { HazeInput.Sources(backdrop.hazeState) }
        Modifier.hazeBlur(input = input, style = HazeMaterials.thin(containerColor = colors.surface))
    } else {
        Modifier.background(colors.surfaceContainerLow)
    }

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(
            modifier = modifier
                .clip(shape)
                .then(fill)
                .border(width = Dp.Hairline, color = colors.outlineVariant, shape = shape),
        ) {
            content()
        }
    }
}
