@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * A persistent frosted-glass sheet that hosts changing [content] (typically a nested
 * `NavDisplay`), so the expensive blur surface is created once while only its content animates.
 *
 * - Compact width: anchored to the bottom edge with rounded top corners; the glass extends under
 *   the navigation bar / keyboard while [content] is padded above them.
 * - Medium width and up: a centered, width-limited card with all corners rounded.
 *
 * Both modes share one layout tree (only parameters change), so [content] keeps its state when
 * the window size class changes (rotation, desktop resize). The sheet wraps [content]'s height;
 * animate that height from the content side (e.g. `NavDisplay(sizeTransform = …)`).
 */
@Composable
public fun MetoGlassSheet(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isWideWindow = currentWindowAdaptiveInfoV2().windowSizeClass
        .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND)
    val largeShape = MaterialTheme.shapes.large

    val outerInsets = if (isWideWindow) WindowInsets.safeDrawing else WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    val outerPadding = if (isWideWindow) PaddingValues(MetoSpacing.xl) else PaddingValues(top = MetoSpacing.xxxl)
    val innerInsets = if (isWideWindow) {
        WindowInsets(0, 0, 0, 0)
    } else {
        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)
    }
    val shape = if (isWideWindow) {
        largeShape
    } else {
        largeShape.copy(bottomStart = CornerSize(0.dp), bottomEnd = CornerSize(0.dp))
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(outerInsets)
            .padding(outerPadding),
        contentAlignment = if (isWideWindow) Alignment.Center else Alignment.BottomCenter,
    ) {
        MetoGlassSurface(
            modifier = Modifier
                .widthIn(max = if (isWideWindow) MetoSpacing.formMaxWidth else Dp.Unspecified)
                .fillMaxWidth(),
            shape = shape,
        ) {
            Box(modifier = Modifier.windowInsetsPadding(innerInsets)) {
                content()
            }
        }
    }
}
