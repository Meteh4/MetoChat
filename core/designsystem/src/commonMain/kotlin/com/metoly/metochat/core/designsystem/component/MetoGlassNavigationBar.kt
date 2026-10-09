package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.decoration.glassLens
import com.metoly.metochat.core.designsystem.haptics.HapticOnNewValue
import com.metoly.metochat.core.designsystem.haptics.selectionChanged
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

// ---------------------------------------------------------------------------
// iOS 26 tab bar metrics (measured from FabBar / Apple HIG / the iOS 26 UI Kit)
// ---------------------------------------------------------------------------
private val BAR_HEIGHT: Dp = 62.dp
private val BAR_HORIZONTAL_INSET: Dp = 21.dp
private val BAR_BOTTOM_INSET: Dp = 21.dp
private val INDICATOR_INSET: Dp = 2.dp
private val TAB_ICON_SIZE: Dp = 18.dp
private val TAB_LABEL_FONT_SIZE = 10.sp
private val ICON_TEXT_GAP: Dp = 2.dp
private const val FALLBACK_INDICATOR_ALPHA = 0.15f
private const val BORDER_ALPHA = 0.2f
private val BORDER_WIDTH: Dp = 2.dp
private const val UNSELECTED_ALPHA = 0.6f

/**
 * Floating liquid-glass navigation bar matching the iOS 26 tab bar.
 *
 * A capsule-shaped glass container [BAR_HEIGHT] tall, inset [BAR_HORIZONTAL_INSET] from each
 * screen edge and [BAR_BOTTOM_INSET] above the navigation bar. A clear glass lens slides behind
 * the selected item (on devices with runtime shaders; a tinted surface elsewhere). Animated
 * values are read only while drawing, so changing the selection never recomposes the bar's
 * content.
 *
 * Place [MetoGlassNavigationBarItem]s in [content]; items share the width equally.
 */
@Composable
public fun MetoGlassNavigationBar(
    selectedIndex: Int,
    itemCount: Int,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    if (itemCount <= 0) return

    val colors = MaterialTheme.colorScheme
    val backdrop = LocalMetoBackdropState.current
    val animatedIndex = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "SelectedNavigationItem",
    )

    // Regular glass for the bar container. Liquid glass keeps its lit rim for the edge
    // definition iOS 26's tab bar has; frosted and opaque bars get a subtle border.
    val glass = glassFill(backdrop = backdrop, shape = CircleShape, opaqueColor = colors.surfaceContainer, withRim = true)
    val border = if (glass.kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = BORDER_WIDTH, color = colors.onSurface.copy(alpha = BORDER_ALPHA), shape = CircleShape)
    }

    // Clear glass for the selection indicator (the iOS 26 tab bar "droplet"); null on older
    // devices where haze-glass cannot render.
    val indicatorGlass = glassLens(backdrop)

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        // Custom layout: lays out the indicator and the item row in the same space, with the
        // indicator behind. No SubcomposeLayout or BoxWithConstraints — just one measure pass.
        MetoNavigationBarLayout(
            selectedIndex = animatedIndex,
            itemCount = itemCount,
            modifier = modifier
                .navigationBarsPadding()
                .padding(horizontal = BAR_HORIZONTAL_INSET, bottom = BAR_BOTTOM_INSET)
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .clip(CircleShape)
                .then(glass.modifier)
                .then(border),
        ) {
            // Indicator (layoutId = "indicator")
            Box(
                modifier = Modifier
                    .layoutId("indicator")
                    .fillMaxHeight()
                    .padding(INDICATOR_INSET)
                    .clip(CircleShape)
                    .then(indicatorGlass ?: Modifier.background(colors.primary.copy(alpha = FALLBACK_INDICATOR_ALPHA))),
            )
            // Tab items (layoutId = "items")
            Row(
                modifier = Modifier
                    .layoutId("items")
                    .fillMaxSize()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * Lays out two children in the same space: the indicator (1 / [itemCount] wide, animated
 * horizontally) behind the items row. One measure pass, no recomposition for animation.
 */
@Composable
private fun MetoNavigationBarLayout(
    selectedIndex: State<Float>,
    itemCount: Int,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, constraints ->
        val indicator = measurables.single { it.layoutId == "indicator" }
        val items = measurables.single { it.layoutId == "items" }

        val itemWidthPx = constraints.maxWidth / itemCount

        // Indicator: 1/N wide, full height (minus insets drawn by padding).
        val indicatorConstraints = Constraints.fixed(itemWidthPx, constraints.maxHeight)
        val indicatorPlaceable = indicator.measure(indicatorConstraints)

        // Items row: full size.
        val itemsPlaceable = items.measure(constraints)

        layout(constraints.maxWidth, constraints.maxHeight) {
            val offsetPx = (selectedIndex.value * itemWidthPx).roundToInt()
            indicatorPlaceable.place(offsetPx, 0)
            itemsPlaceable.place(0, 0)
        }
    }
}

/**
 * One destination of a [MetoGlassNavigationBar].
 *
 * Shows an icon above a label, tinted with the accent colour when selected. The item emits a
 * selection haptic the first time it becomes selected.
 */
@Composable
public fun RowScope.MetoGlassNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: DrawableResource,
    label: String,
    modifier: Modifier = Modifier,
) {
    HapticOnNewValue(selected.takeIf { it }) { selectionChanged() }

    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = UNSELECTED_ALPHA)
        },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "NavigationItemColor",
    )

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Column(
            modifier = modifier
                .weight(1f)
                .selectable(selected = selected, onClick = onClick, role = Role.Tab)
                .padding(vertical = MetoSpacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.size(TAB_ICON_SIZE),
            )
            Spacer(modifier = Modifier.height(ICON_TEXT_GAP))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = TAB_LABEL_FONT_SIZE,
                    fontWeight = FontWeight.SemiBold,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
