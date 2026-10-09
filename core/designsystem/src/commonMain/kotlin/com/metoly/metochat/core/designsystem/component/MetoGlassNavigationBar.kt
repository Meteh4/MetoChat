package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private const val BAR_WIDTH_FRACTION = 0.7f
private const val GLOW_ALPHA = 0.35f
private const val GLOW_RADIUS_FRACTION = 0.75f
private const val INDICATOR_STROKE_WIDTH = 12f
private const val UNSELECTED_ALPHA = 0.35f
private const val BORDER_ALPHA = 0.2f
private val BorderWidth = 2.dp
private const val UNSELECTED_SCALE = 0.98f

/**
 * Floating frosted-glass pill navigation bar (WrapChat style).
 *
 * It is Material 3 liquid glass over the nearest [LocalMetoBackdropState] (frosted blur where
 * liquid glass cannot be drawn, an opaque container without a backdrop).
 * Under the selected item it draws a soft primary glow and, along the pill's top edge, a gradient
 * dash; both spring to the new item. Animated values are read only while drawing, so changing
 * the selection never recomposes the bar's content.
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
    val colors = MaterialTheme.colorScheme
    val backdrop = LocalMetoBackdropState.current
    val animatedIndex = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow),
        label = "SelectedNavigationItem",
    )
    // The one glass with an outline: liquid glass keeps its lit rim, frosted and opaque bars get a
    // 2dp border instead.
    val glass = glassFill(backdrop = backdrop, shape = CircleShape, opaqueColor = colors.surfaceContainer, withRim = true)
    val border = if (glass.kind == GlassKind.Liquid) {
        Modifier
    } else {
        Modifier.border(width = BorderWidth, color = colors.onSurface.copy(alpha = BORDER_ALPHA), shape = CircleShape)
    }

    CompositionLocalProvider(LocalContentColor provides colors.onSurface) {
        Row(
            modifier = modifier
                .navigationBarsPadding()
                .padding(bottom = MetoSpacing.sm)
                .fillMaxWidth(BAR_WIDTH_FRACTION)
                .clip(CircleShape)
                .then(glass.modifier)
                .then(border)
                .selectionGlow(animatedIndex, itemCount, colors.primary)
                .selectionDash(animatedIndex, itemCount, colors.primary)
                .selectableGroup(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** One destination of a [MetoGlassNavigationBar]. */
@Composable
public fun RowScope.MetoGlassNavigationBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: DrawableResource,
    label: String,
    modifier: Modifier = Modifier,
) {
    val alpha by animateFloatAsState(if (selected) 1f else UNSELECTED_ALPHA, label = "NavigationItemAlpha")
    val scale by animateFloatAsState(if (selected) 1f else UNSELECTED_SCALE, label = "NavigationItemScale")

    Column(
        modifier = modifier
            .weight(1f)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
            }
            .padding(vertical = MetoSpacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(painter = painterResource(icon), contentDescription = null)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Soft radial glow centered under the (animated) selected item. */
private fun Modifier.selectionGlow(index: State<Float>, itemCount: Int, color: Color): Modifier = drawBehind {
    if (itemCount <= 0) return@drawBehind
    val itemWidth = size.width / itemCount
    val center = Offset(x = itemWidth * (index.value + 0.5f), y = size.height / 2)
    val radius = size.height * GLOW_RADIUS_FRACTION
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = GLOW_ALPHA), Color.Transparent),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}

/**
 * Gradient dash (half an item wide) running along the pill's top contour above the selected item.
 * The contour path is cached per size; only the dash phase changes while animating.
 */
private fun Modifier.selectionDash(index: State<Float>, itemCount: Int, color: Color): Modifier = drawWithCache {
    val radius = size.height / 2
    val arcLength = (PI * radius / 2).toFloat()
    val straightLength = (size.width - 2 * radius).coerceAtLeast(0f)
    val contourLength = 2 * arcLength + straightLength
    val contour = Path().apply {
        moveTo(0f, radius)
        arcTo(Rect(0f, 0f, 2 * radius, 2 * radius), 180f, 90f, false)
        lineTo(size.width - radius, 0f)
        arcTo(Rect(size.width - 2 * radius, 0f, size.width, 2 * radius), 270f, 90f, false)
    }

    // Distance along the contour (left middle -> over the top -> right middle) above x.
    fun distanceAt(x: Float): Float = when {
        x < radius -> radius * acos(((radius - x) / radius).coerceIn(-1f, 1f))
        x > size.width - radius ->
            arcLength + straightLength + radius * asin(((x - (size.width - radius)) / radius).coerceIn(-1f, 1f))
        else -> arcLength + (x - radius)
    }

    onDrawWithContent {
        drawContent()
        if (itemCount <= 0 || contourLength <= 0f) return@onDrawWithContent
        val itemWidth = size.width / itemCount
        val dashLength = itemWidth / 2
        val centerX = itemWidth * (index.value + 0.5f)
        val dashStart = distanceAt(centerX) - dashLength / 2
        val intervals = floatArrayOf(dashLength, contourLength)
        // Phase that starts the single visible dash at dashStart, normalized to [0, period).
        val period = dashLength + contourLength
        val phase = ((-dashStart % period) + period) % period
        drawPath(
            path = contour,
            brush = Brush.horizontalGradient(
                colors = listOf(Color.Transparent, color, Color.Transparent),
                startX = centerX - dashLength / 2,
                endX = centerX + dashLength / 2,
            ),
            style = Stroke(
                width = INDICATOR_STROKE_WIDTH,
                cap = StrokeCap.Round,
                pathEffect = PathEffect.dashPathEffect(intervals, phase = phase),
            ),
        )
    }
}
