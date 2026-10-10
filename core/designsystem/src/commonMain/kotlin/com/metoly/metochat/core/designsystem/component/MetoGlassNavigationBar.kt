package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import kotlin.math.roundToInt

// ---------------------------------------------------------------------------
// iOS 26 tab bar metrics (measured from FabBar / Apple HIG / the iOS 26 UI Kit)
// ---------------------------------------------------------------------------
private val BAR_HEIGHT: Dp = 62.dp
/** Width of one tab cell. The bar is as wide as its cells, so tighter cells make a narrower bar. */
private val BAR_CELL_WIDTH: Dp = 84.dp
private val BAR_BOTTOM_INSET: Dp = 21.dp

/** Gap between the lens and the bar's edge, and between the lens and its tab cell. */
private val LENS_INSET: Dp = 2.dp

/** Extra glass around the lens, so its rim samples the content just outside the bar. */
private val GLASS_OUTSET: Dp = 12.dp

/**
 * The lens swells to this size under the finger. At rest it is 54dp tall inside the 62dp bar;
 * swollen it is about 70dp, so it rises past the bar's edges as the iOS 26 lens does.
 */
private const val LENS_PRESSED_SCALE = 1.3f

/**
 * The whole bar swells slightly under any touch, the way iOS 26 answers a press. An estimate
 * tuned by eye, not measured from Apple's bar: adjust it on a device.
 */
private const val BAR_PRESSED_SCALE = 1.04f
private const val FALLBACK_LENS_ALPHA = 0.15f
private const val BORDER_ALPHA = 0.2f
private val BORDER_WIDTH: Dp = 2.dp
private const val UNSELECTED_ALPHA = 0.6f

/**
 * Z-order of the layers the lens refracts. The page is at 0. The bar tint is a source at
 * [CONTAINER_Z], unblurred, so the lens sees the sharp page through it. The lens window sits above.
 */
private const val CONTAINER_Z = 1f
private const val LENS_WINDOW_Z = 2f

/** TEMP: tint of the bar container for the refraction test. */
private val TEST_BAR_TINT: Color = Color(0x991E88E5)

/** The bar's own container blurs the backdrop only, never the tabs it holds. */
private val BACKDROP_ONLY: HazeSourceSelection =
    HazeSourceSelection.All.where { source -> source.zIndex < CONTAINER_Z }

/**
 * Floating liquid-glass navigation bar matching the iOS 26 tab bar.
 *
 * A capsule-shaped glass container [BAR_HEIGHT] tall, inset from each screen edge and above the
 * navigation bar. The selection is a lens that the user can drag between tabs: it follows the
 * finger, swells past the bar's edges, and springs onto the nearest tab on release. While it is
 * active it is clear liquid glass that refracts the tab under it, drawn in the primary colour; at
 * rest it is a plain tinted disc, so an idle bar does no blur work. Any touch on the bar swells the
 * bar itself slightly. Tabs outside the lens keep the unselected colour.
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
    // A selection outside the tabs (fewer tabs now, or a stale index) is clamped to the nearest tab.
    val selected = selectedIndex.coerceIn(0, itemCount - 1)
    val lens = rememberMetoLensState(selected, itemCount, insetPx)
    val selectedState = rememberUpdatedState(selected)
    val onSelectState = rememberUpdatedState(onSelect)
    val touch = remember { MutableInteractionSource() }
    val barScale = rememberBarPressScale(touch)

    // Selection made outside the bar (a system back, a deep link): the lens travels to it. While a
    // finger drags the lens, the selection follows the lens and needs no animation of its own.
    LaunchedEffect(selected) {
        if (!lens.isDragging) lens.settleTo(selected.toFloat())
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
    val border = barBorder(glass.kind, colors.onSurface)

    val lensIdle = Modifier.background(colors.primary.copy(alpha = FALLBACK_LENS_ALPHA), CircleShape)
    val lensPress = glassPressScale(lens.interactionSource, pressedScale = LENS_PRESSED_SCALE)
    val lensActive by lens.isActive
    // The glass fades with the lens. Its opacity is animated and applied through the Haze style, so
    // the glass is composed only while it is visible: an idle bar does no blur work.
    val glassAvailable = backdrop != null && isGlassRenderingSupported
    val glassFade = animateFloatAsState(
        targetValue = if (lensActive && glassAvailable) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
    )
    val glassComposed by remember { derivedStateOf { glassFade.value > 0f } }
    val lensGlass = glassLens(backdrop, lens.interactionSource, opacity = glassFade.value)
    val lensSource = if (backdrop != null && glassAvailable) {
        Modifier.hazeSource(backdrop.hazeState, zIndex = LENS_WINDOW_Z)
    } else {
        Modifier
    }
    val containerSource = if (backdrop != null) {
        Modifier.hazeSource(backdrop.hazeState, zIndex = CONTAINER_Z)
    } else {
        Modifier
    }
    val unselectedColor = colors.onSurfaceVariant.copy(alpha = UNSELECTED_ALPHA)

    // Tab positions are indices from the left, so the bar keeps left-to-right layout: a right-to-left
    // Row would reverse the tabs against the lens geometry.
    CompositionLocalProvider(
        LocalContentColor provides colors.onSurface,
        LocalLayoutDirection provides LayoutDirection.Ltr,
    ) {
        // No clip here: the lens swells past the bar's edges, so only the container is clipped.
        Box(
            modifier = modifier
                .navigationBarsPadding()
                .padding(bottom = BAR_BOTTOM_INSET)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(BAR_CELL_WIDTH * itemCount)
                    .height(BAR_HEIGHT)
                    .onSizeChanged { size -> lens.updateBarSize(size.width.toFloat(), size.height.toFloat()) }
                    .metoNavigationGestures(
                        lens = lens,
                        itemCount = itemCount,
                        selectedIndex = selectedState,
                        onSelect = onSelectState,
                        haptics = haptics,
                        touch = touch,
                    )
                    .selectableGroup(),
            ) {
                BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { scaleX = barScale.value; scaleY = barScale.value }) {
                    Box(modifier = Modifier.fillMaxSize().clip(CircleShape).then(glass.modifier).then(border))
                    // The tint is its own unblurred source, so the lens refracts the sharp page under it.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .then(containerSource)
                            .background(TEST_BAR_TINT),
                    )
                    BarLayers(
                        lens = lens,
                        itemCount = itemCount,
                        lensSource = if (glassComposed) lensSource else Modifier,
                        lensGlass = if (glassComposed) lensGlass else null,
                        lensIdle = lensIdle,
                        lensFade = glassFade,
                        lensPress = lensPress,
                        unselectedColor = unselectedColor,
                        selectedColor = colors.primary,
                        content = content,
                    )
                }
            }
        }
    }
}

/** The bar's touch response: it swells while any touch presses it, with the motion scheme's fast spring. */
@Composable
private fun rememberBarPressScale(touch: MutableInteractionSource): State<Float> {
    val pressed by touch.collectIsPressedAsState()
    return animateFloatAsState(
        targetValue = if (pressed) BAR_PRESSED_SCALE else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
}

/** Frosted and opaque bars get a subtle outline; liquid glass gets its lit rim instead. */
private fun barBorder(kind: GlassKind, color: Color): Modifier =
    if (kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = BORDER_WIDTH, color = color.copy(alpha = BORDER_ALPHA), shape = CircleShape)
    }

/**
 * The layers of the bar, drawn in order:
 * 1. the unselected tabs, shown everywhere outside the lens;
 * 2. the lens tint, at rest only;
 * 3. the lens window: the selected-colour tabs, drawn at their bar positions and clipped to the
 *    lens. While the lens is active the window is the source the glass refracts;
 * 4. the lens glass, while it is active.
 */
@Composable
@Suppress("LongParameterList") // Each is a distinct layer input of the bar; a holder would only hide them.
private fun BoxWithConstraintsScope.BarLayers(
    lens: MetoLensState,
    itemCount: Int,
    lensSource: Modifier,
    lensGlass: Modifier?,
    lensIdle: Modifier,
    lensFade: State<Float>,
    lensPress: State<Float>,
    unselectedColor: Color,
    selectedColor: Color,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxSize().drawWithContent {
            // Unselected tabs show everywhere except under the lens, which shows the selected ones.
            val rect = lens.lensRect(lens.lensScaleX(lensPress.value), lens.lensScaleY(lensPress.value))
            clipPath(lensOval(rect), ClipOp.Difference) { drawContent() }
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides unselectedColor) { content() }
    }

    Box(
        modifier = Modifier
            .align(Alignment.CenterStart)
            .lensGeometry(lens, itemCount, lensPress)
            .graphicsLayer { alpha = 1f - lensFade.value }
            .then(lensIdle),
    )

    LensWindow(
        lens = lens,
        lensPress = lensPress,
        source = lensSource,
        color = selectedColor,
        content = content,
    )

    lensGlass?.let { glass ->
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .glassGeometry(lens, lensPress)
                .then(glass),
        )
    }
}

/**
 * The selected-colour tabs, laid out exactly where the unselected tabs are (no offset), clipped to
 * the lens and scaled about the lens centre. Only the lens' rectangle is drawn, so it reads as the
 * selected tab under the lens. [clearAndSetSemantics] hides the copy from accessibility, since the
 * unselected row is announced.
 */
@Composable
private fun BoxWithConstraintsScope.LensWindow(
    lens: MetoLensState,
    lensPress: State<Float>,
    source: Modifier,
    color: Color,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxSize()
            .then(source)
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
                clipPath(lensOval(lens.lensRect(scaleX = 1f, scaleY = 1f)), ClipOp.Intersect) { drawContent() }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides color) { content() }
    }
}

/**
 * The glass box: the lens' box grown by [GLASS_OUTSET] on every side and centred on the lens, so the
 * glass rim reaches past the bar and samples the content around it. Scaled with the lens.
 */
private fun Modifier.glassGeometry(lens: MetoLensState, lensPress: State<Float>): Modifier =
    layout { measurable, _ ->
        val inset = LENS_INSET.toPx()
        val outset = GLASS_OUTSET.toPx()
        val width = (lens.cellPx - 2f * inset + 2f * outset).roundToInt().coerceAtLeast(0)
        val height = (lens.barHeight.floatValue - 2f * inset + 2f * outset).roundToInt().coerceAtLeast(0)
        val placeable = measurable.measure(Constraints.fixed(width, height))
        layout(width, height) { placeable.place(0, 0) }
    }.graphicsLayer {
        translationX = lens.position * lens.cellPx + (LENS_INSET - GLASS_OUTSET).toPx()
        val press = lensPress.value
        scaleX = lens.lensScaleX(press)
        scaleY = lens.lensScaleY(press)
    }

/** The lens outline: an oval filling [rect], the same shape as the glass and the lens tint. */
private fun lensOval(rect: Rect): Path = Path().apply { addOval(rect) }

/** Places a lens-sized box on the lens' cell, scaled and translated with the lens. */
private fun Modifier.lensGeometry(lens: MetoLensState, itemCount: Int, lensPress: State<Float>): Modifier =
    fillMaxHeight()
        .padding(vertical = LENS_INSET)
        .fillMaxWidth(1f / itemCount)
        .padding(horizontal = LENS_INSET)
        .graphicsLayer {
            translationX = lens.position * lens.cellPx
            val press = lensPress.value
            scaleX = lens.lensScaleX(press)
            scaleY = lens.lensScaleY(press)
        }
