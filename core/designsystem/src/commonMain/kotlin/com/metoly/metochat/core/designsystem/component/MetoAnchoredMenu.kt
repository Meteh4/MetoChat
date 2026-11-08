@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * The app's anchored popover: one frosted-glass card, [MetoSpacing.xs] tall padding above and
 * below its content, that grows out of its anchor — the parent layout of this call, exactly like
 * Material's `DropdownMenu` or [MetoDropdownMenu]. Unlike the pills of [MetoDropdownMenu], which
 * only carry a row each, this card holds arbitrary [content]: a header (e.g. a strip of one-tap
 * reactions), a divider and rows of its own.
 *
 * The card opens below its anchor, above it when there is no room, lines up with the anchor's
 * nearer window edge, and is clamped inside the window margins. Its width follows the window, not
 * the anchor, so a narrow anchor (a short message bubble) still gets a menu with room for its
 * content.
 *
 * Tapping anywhere outside the card, or Back, dismisses it through [onDismissRequest]; choosing a
 * row is the caller's business (this component never runs an action by itself, so a caller that
 * has to close a screen-level state first can do it in its own order).
 *
 * The card is placed in its own window, so it blurs the overlay backdrop
 * (`MetoGlassSurface(useOverlayBackdrop = true)`): the app shell captures the screen
 * (`RootNavigation`), and without any backdrop the card is opaque.
 *
 * Only an opening animation runs: the call site composes this component while the menu is open, so
 * dismissing it removes the window at once, as Material's menu does.
 *
 * @param modifier Applied to the card, the only surface this component owns: never to the
 *   anchor.
 * @param offset Gap between the anchor and the card; `x` moves the card in from the anchor edge it
 *   lines up with.
 */
@Composable
public fun MetoAnchoredMenu(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, MetoSpacing.sm),
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val density = LocalDensity.current
    // Written by the position provider (layout), read only while drawing.
    var transformOrigin by remember { mutableStateOf(TransformOrigin(0f, 0f)) }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        // One frame for the window to be placed, which tells which way the card grows.
        withFrameNanos { }
        progress.animateTo(1f, motion.fastSpatialSpec<Float>())
    }

    val positionProvider = remember(offset, density) {
        with(density) {
            AnchoredMenuPositionProvider(
                gap = IntOffset(offset.x.roundToPx(), offset.y.roundToPx()),
                margin = IntOffset(WindowMarginX.roundToPx(), WindowMarginY.roundToPx()),
                onTransformOrigin = { origin -> transformOrigin = origin },
            )
        }
    }
    val enterShiftPx = with(density) { EnterShift.toPx() }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        // Inside the window: its bounds, less the margins, are what the card may take — a menu
        // taller than the window scrolls instead of losing its last rows.
        BoxWithConstraints {
            val cardWidth = (maxWidth - WindowMarginX * 2).coerceIn(MenuMinWidth, MenuMaxWidth)
            val cardMaxHeight = if (maxHeight == Dp.Infinity) {
                Dp.Unspecified
            } else {
                (maxHeight - WindowMarginY * 2).coerceAtLeast(MenuMinHeight)
            }
            MetoAnchoredMenuCard(
                modifier = modifier
                    .width(cardWidth)
                    .heightIn(max = cardMaxHeight)
                    .graphicsLayer {
                        val value = progress.value
                        val origin = transformOrigin
                        alpha = value.coerceIn(0f, 1f)
                        val scale = ENTER_SCALE + (1f - ENTER_SCALE) * value
                        scaleX = scale
                        scaleY = scale
                        // Opening down, the card comes from above the anchor; opening up, from below.
                        translationY = (1f - value) * enterShiftPx * if (origin.pivotFractionY == 1f) 1f else -1f
                        this.transformOrigin = origin
                    },
                content = content,
            )
        }
    }
}

/**
 * The glass body of [MetoAnchoredMenu] without its window and opening, so a preview can draw it.
 */
@Composable
internal fun MetoAnchoredMenuCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    MetoGlassSurface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        fullyBlurred = true,
        useOverlayBackdrop = true,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = MetoSpacing.xs),
            content = content,
        )
    }
}

/**
 * Places the card under the anchor (over it when it does not fit), lined up with the anchor edge
 * nearer to the window edge, inside the window margins. Reports where the card grows from.
 */
private class AnchoredMenuPositionProvider(
    private val gap: IntOffset,
    private val margin: IntOffset,
    private val onTransformOrigin: (TransformOrigin) -> Unit,
) : PopupPositionProvider {
    @Suppress("unused") // PopupPositionProvider contract requires layoutDirection.
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val alignRight = anchorBounds.center.x > windowSize.width / 2
        val preferredX = if (alignRight) {
            anchorBounds.right - gap.x - popupContentSize.width
        } else {
            anchorBounds.left + gap.x
        }
        val maxX = (windowSize.width - margin.x - popupContentSize.width).coerceAtLeast(margin.x)
        val x = preferredX.coerceIn(margin.x, maxX)

        val below = anchorBounds.bottom + gap.y
        val above = anchorBounds.top - gap.y - popupContentSize.height
        val opensDown = below + popupContentSize.height <= windowSize.height - margin.y || above < margin.y
        val maxY = (windowSize.height - margin.y - popupContentSize.height).coerceAtLeast(margin.y)
        val y = if (opensDown) below.coerceAtMost(maxY) else above.coerceAtLeast(margin.y)

        onTransformOrigin(TransformOrigin(if (alignRight) 1f else 0f, if (opensDown) 0f else 1f))
        return IntOffset(x, y)
    }
}

private const val ENTER_SCALE = 0.9f
private val EnterShift = MetoSpacing.sm
private val MenuMinWidth = 200.dp

/** Shortest the card may get before it scrolls; below this it would show a single row. */
private val MenuMinHeight = 160.dp

/** Wide enough for a header of seven 48dp targets (the message menu's quick reactions and its "+"). */
private val MenuMaxWidth = 344.dp
private val WindowMarginX = MetoSpacing.sm
private val WindowMarginY = MetoSpacing.xxxl
