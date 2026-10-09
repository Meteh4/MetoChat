package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassLens
import com.metoly.metochat.core.designsystem.decoration.glassPressScale
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics

// ---------------------------------------------------------------------------
// iOS 26 tab bar metrics (measured from FabBar / Apple HIG / the iOS 26 UI Kit)
// ---------------------------------------------------------------------------
private val BAR_HEIGHT: Dp = 62.dp
private val BAR_HORIZONTAL_INSET: Dp = 21.dp
private val BAR_BOTTOM_INSET: Dp = 21.dp

/** Gap between the lens and the bar's edge, and between the lens and its tab cell. */
private val LENS_INSET: Dp = 4.dp
private const val LENS_PRESSED_SCALE = 1.08f
private const val FALLBACK_LENS_ALPHA = 0.15f
private const val BORDER_ALPHA = 0.2f
private val BORDER_WIDTH: Dp = 2.dp
private const val UNSELECTED_ALPHA = 0.6f

/**
 * Floating liquid-glass navigation bar matching the iOS 26 tab bar.
 *
 * A capsule-shaped glass container [BAR_HEIGHT] tall, inset from each screen edge and above the
 * navigation bar. The selection is a clear glass lens that the user can drag between tabs: it
 * follows the finger, stretches as it moves, lights up and swells under the finger, and springs
 * onto the nearest tab on release. The label and icon of each tab are drawn twice: in the
 * unselected colour everywhere, and in the primary colour only inside the lens, so the focused
 * colour is revealed as the lens passes over a tab.
 *
 * Tabs are placed in [content] as [MetoGlassNavigationBarItem]s; they share the width equally.
 *
 * @param selectedIndex The selected tab. The lens follows it when it changes from outside.
 * @param itemCount The number of tabs, which must match the items in [content].
 * @param onSelect Called with the tab the user taps or drags the lens onto. It is called for the
 *   current tab too, so a tap can scroll that tab to the top.
 */
@Composable
public fun MetoGlassNavigationBar(
    selectedIndex: Int,
    itemCount: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    if (itemCount <= 0) return

    val colors = MaterialTheme.colorScheme
    val backdrop = LocalMetoBackdropState.current
    val haptics = rememberMetoHaptics()
    val insetPx = with(LocalDensity.current) { LENS_INSET.toPx() }
    val lens = rememberMetoLensState(selectedIndex, itemCount, insetPx)
    val selectedState = rememberUpdatedState(selectedIndex)
    val onSelectState = rememberUpdatedState(onSelect)

    // Selection made outside the bar (a system back, a deep link): the lens travels to it. While a
    // finger drags the lens, the selection follows the lens and needs no animation of its own.
    LaunchedEffect(selectedIndex) {
        if (!lens.isDragging) lens.settleTo(selectedIndex.toFloat())
    }

    // Regular glass for the bar container. Liquid glass keeps its lit rim for the edge definition
    // iOS 26's tab bar has; frosted and opaque bars get a subtle border.
    val glass = glassFill(backdrop = backdrop, shape = CircleShape, opaqueColor = colors.surfaceContainer, withRim = true)
    val border = if (glass.kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = BORDER_WIDTH, color = colors.onSurface.copy(alpha = BORDER_ALPHA), shape = CircleShape)
    }

    // The lens: clear liquid glass where it can be drawn, a tinted disc elsewhere.
    val lensFill = glassLens(backdrop, lens.interactionSource)
        ?: Modifier.background(colors.primary.copy(alpha = FALLBACK_LENS_ALPHA), CircleShape)
    val lensPress = glassPressScale(lens.interactionSource, pressedScale = LENS_PRESSED_SCALE)
    val unselectedColor = colors.onSurfaceVariant.copy(alpha = UNSELECTED_ALPHA)

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Box(
            modifier = modifier
                .navigationBarsPadding()
                .padding(horizontal = BAR_HORIZONTAL_INSET)
                .padding(bottom = BAR_BOTTOM_INSET)
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .onSizeChanged { size -> lens.updateBarSize(size.width.toFloat(), size.height.toFloat()) }
                .clip(CircleShape)
                .then(glass.modifier)
                .then(border)
                .metoNavigationGestures(
                    lens = lens,
                    itemCount = itemCount,
                    selectedIndex = selectedState,
                    onSelect = onSelectState,
                    haptics = haptics,
                )
                .selectableGroup(),
        ) {
            BarLayers(
                lens = lens,
                itemCount = itemCount,
                lensFill = lensFill,
                lensPress = lensPress,
                unselectedColor = unselectedColor,
                selectedColor = colors.primary,
                content = content,
            )
        }
    }
}

/**
 * The three layers of the bar, drawn in order: the unselected tabs (cut away under the lens), the
 * lens, and the selected-colour tabs (visible only inside the lens).
 */
@Composable
private fun BoxScope.BarLayers(
    lens: MetoLensState,
    itemCount: Int,
    lensFill: Modifier,
    lensPress: State<Float>,
    unselectedColor: Color,
    selectedColor: Color,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .drawWithContent {
                val rect = lens.lensRect(lens.lensScaleX(lensPress.value), lens.lensScaleY(lensPress.value))
                clipToRect(rect, ClipOp.Difference) { drawContent() }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides unselectedColor) { content() }
    }

    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .fillMaxHeight()
            .padding(vertical = LENS_INSET)
            .fillMaxWidth(1f / itemCount)
            .padding(horizontal = LENS_INSET)
            .graphicsLayer {
                translationX = lens.position * lens.cellPx
                val press = lensPress.value
                scaleX = lens.lensScaleX(press)
                scaleY = lens.lensScaleY(press)
            }
            .then(lensFill),
    )

    // Announced once, by the unselected layer.
    Row(
        modifier = Modifier
            .fillMaxSize()
            .clearAndSetSemantics { }
            .drawWithContent {
                val rect = lens.lensRect(lens.lensScaleX(lensPress.value), lens.lensScaleY(lensPress.value))
                clipToRect(rect, ClipOp.Intersect) { drawContent() }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides selectedColor) { content() }
    }
}
