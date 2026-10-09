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
import androidx.compose.ui.graphics.TransformOrigin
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
import com.metoly.metochat.core.designsystem.decoration.isGlassRenderingSupported
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.hazeSource

// ---------------------------------------------------------------------------
// iOS 26 tab bar metrics (measured from FabBar / Apple HIG / the iOS 26 UI Kit)
// ---------------------------------------------------------------------------
private val BAR_HEIGHT: Dp = 62.dp
private val BAR_HORIZONTAL_INSET: Dp = 21.dp
private val BAR_BOTTOM_INSET: Dp = 21.dp

/** Gap between the lens and the bar's edge, and between the lens and its tab cell. */
private val LENS_INSET: Dp = 4.dp

/**
 * The lens swells to this size under the finger. At rest it is 54dp tall inside the 62dp bar;
 * swollen it is about 70dp, so it rises past the bar's edges as the iOS 26 lens does.
 */
private const val LENS_PRESSED_SCALE = 1.3f
private const val FALLBACK_LENS_ALPHA = 0.15f
private const val BORDER_ALPHA = 0.2f
private val BORDER_WIDTH: Dp = 2.dp
private const val UNSELECTED_ALPHA = 0.6f

/**
 * Z-order of the tab content. The lens refracts everything captured at this order or above the
 * backdrop, so the icons under the lens are refracted together with the backdrop.
 */
private const val BAR_CONTENT_Z = 1f

/** The bar's own container blurs the backdrop only, never the icons it holds. */
private val BACKDROP_ONLY: HazeSourceSelection =
    HazeSourceSelection.All.where { source -> source.zIndex < BAR_CONTENT_Z }

/**
 * Floating liquid-glass navigation bar matching the iOS 26 tab bar.
 *
 * A capsule-shaped glass container [BAR_HEIGHT] tall, inset from each screen edge and above the
 * navigation bar. The selection is a clear glass lens that the user can drag between tabs: it
 * follows the finger, swells past the bar's edges and lights up under the finger, stretches as it
 * moves, and springs onto the nearest tab on release. The lens refracts the tab icons beneath it
 * as well as the backdrop. The selected colour is drawn only inside the lens, so it is revealed
 * as the lens passes over a tab.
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
    val glass = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = colors.surfaceContainer,
        withRim = true,
        sourceSelection = BACKDROP_ONLY,
    )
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

    // The tab row is a blur source of its own, above the backdrop, so the lens can refract it.
    val contentSource = if (backdrop != null && isGlassRenderingSupported) {
        Modifier.hazeSource(backdrop.hazeState, zIndex = BAR_CONTENT_Z)
    } else {
        Modifier
    }

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        // No clip here: the lens swells past the bar's edges, so only the container is clipped.
        Box(
            modifier = modifier
                .navigationBarsPadding()
                .padding(horizontal = BAR_HORIZONTAL_INSET)
                .padding(bottom = BAR_BOTTOM_INSET)
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .onSizeChanged { size -> lens.updateBarSize(size.width.toFloat(), size.height.toFloat()) }
                .metoNavigationGestures(
                    lens = lens,
                    itemCount = itemCount,
                    selectedIndex = selectedState,
                    onSelect = onSelectState,
                    haptics = haptics,
                )
                .selectableGroup(),
        ) {
            Box(modifier = Modifier.fillMaxSize().clip(CircleShape).then(glass.modifier).then(border))
            BarLayers(
                lens = lens,
                itemCount = itemCount,
                contentSource = contentSource,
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
 * The layers of the bar, drawn in order:
 * 1. the unselected tabs, the source the lens refracts;
 * 2. the lens, clear glass that refracts the tabs and the backdrop beneath it;
 * 3. the selected-colour tabs, clipped to the lens and scaled about its centre with it, so the
 *    accent icon sits exactly where the lens magnifies the tab.
 */
@Composable
private fun BoxScope.BarLayers(
    lens: MetoLensState,
    itemCount: Int,
    contentSource: Modifier,
    lensFill: Modifier,
    lensPress: State<Float>,
    unselectedColor: Color,
    selectedColor: Color,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize().then(contentSource),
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
            .graphicsLayer {
                val press = lensPress.value
                scaleX = lens.lensScaleX(press)
                scaleY = lens.lensScaleY(press)
                val width = lens.barWidthPx
                transformOrigin = TransformOrigin(if (width > 0f) lens.centerXPx / width else 0.5f, 0.5f)
            }
            .drawWithContent {
                // Unscaled rectangle: the layer scales it along with the tabs.
                clipToRect(lens.lensRect(scaleX = 1f, scaleY = 1f), ClipOp.Intersect) { drawContent() }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides selectedColor) { content() }
    }
}
