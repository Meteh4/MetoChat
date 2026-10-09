package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The app's menu: a stack of frosted-glass pills, [MetoSpacing.xxs] apart, that pops out of its
 * anchor (the parent layout of this call, like Material's `DropdownMenu`).
 *
 * The pills are Material 3 liquid glass (frosted blur where that cannot be drawn) over whatever
 * lies under them ([LocalMetoOverlayBackdropState], else [LocalMetoBackdropState]); without a
 * backdrop they are opaque. The menu opens below the anchor
 * (above it when there is no room), lines up with the anchor's nearer window edge, and the pills
 * spring out one after another, starting with the one next to the anchor.
 *
 * Choosing an item closes the menu ([onDismissRequest]) and then runs the item's action.
 *
 * ```
 * MetoDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
 *     item(Res.string.save, icon = MetoIcons.Download) { onSave() }
 *     item(Res.string.delete, icon = MetoIcons.Delete, isDestructive = true) { onDelete() }
 * }
 * ```
 *
 * @param offset Gap between the anchor and the menu; `x` moves the menu in from the anchor edge
 *   it lines up with.
 */
@Composable
public fun MetoDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, MetoSpacing.xs),
    content: MetoDropdownMenuScope.() -> Unit,
) {
    val items = MetoDropdownMenuScope().apply(content).items
    val motion = MaterialTheme.motionScheme
    val enterSpec = motion.fastSpatialSpec<Float>()
    val exitSpec = motion.fastEffectsSpec<Float>()

    // Kept true until the closing animation ends, so the popup outlives `expanded`.
    var isShowing by remember { mutableStateOf(false) }
    val progresses = remember(items.size) { List(items.size) { Animatable(0f) } }
    // Written by the position provider (layout), read only while drawing.
    var transformOrigin by remember { mutableStateOf(TransformOrigin(0f, 0f)) }

    LaunchedEffect(expanded, progresses) {
        if (expanded) {
            isShowing = true
            // One frame for the popup to be placed, which tells which way it opens.
            withFrameNanos { }
            val opensUp = transformOrigin.pivotFractionY == 1f
            progresses.forEachIndexed { index, progress ->
                val order = if (opensUp) progresses.lastIndex - index else index
                launch {
                    delay(order * STAGGER_MILLIS)
                    progress.animateTo(1f, enterSpec)
                }
            }
        } else if (isShowing) {
            progresses.map { progress -> launch { progress.animateTo(0f, exitSpec) } }.joinAll()
            isShowing = false
        }
    }

    if (!expanded && !isShowing) return

    val density = LocalDensity.current
    val positionProvider = remember(offset, density) {
        with(density) {
            MenuPositionProvider(
                offset = IntOffset(offset.x.roundToPx(), offset.y.roundToPx()),
                margin = IntOffset(WindowMarginX.roundToPx(), WindowMarginY.roundToPx()),
                onTransformOrigin = { transformOrigin = it },
            )
        }
    }
    val enterShiftPx = with(density) { EnterShift.toPx() }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = modifier
                .widthIn(min = PillMinWidth, max = PillMaxWidth)
                // Every pill as wide as the widest label.
                .width(IntrinsicSize.Max),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            items.forEachIndexed { index, item ->
                val progress = progresses.getOrNull(index) ?: return@forEachIndexed
                MenuPill(
                    item = item,
                    enabled = expanded,
                    onClick = {
                        onDismissRequest()
                        item.onClick()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .popIn(progress, enterShiftPx) { transformOrigin },
                )
            }
        }
    }
}

/** Builds the items of a [MetoDropdownMenu]. */
public class MetoDropdownMenuScope internal constructor() {
    internal val items: MutableList<MenuItem> = mutableListOf()

    /** An item labelled with a string resource. */
    public fun item(
        label: StringResource,
        icon: DrawableResource? = null,
        isDestructive: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        items += MenuItem(labelRes = label, labelText = null, icon, isDestructive, enabled, onClick)
    }

    /** An item labelled with a ready string, e.g. one carrying a name. */
    public fun item(
        label: String,
        icon: DrawableResource? = null,
        isDestructive: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        items += MenuItem(labelRes = null, labelText = label, icon, isDestructive, enabled, onClick)
    }
}

@Immutable
internal class MenuItem(
    val labelRes: StringResource?,
    val labelText: String?,
    val icon: DrawableResource?,
    val isDestructive: Boolean,
    val enabled: Boolean,
    val onClick: () -> Unit,
)

/** Fades, scales and slides a pill in from the anchor side as [progress] goes from 0 to 1. */
private fun Modifier.popIn(
    progress: Animatable<Float, AnimationVector1D>,
    enterShiftPx: Float,
    transformOrigin: () -> TransformOrigin,
): Modifier = graphicsLayer {
    val value = progress.value
    val origin = transformOrigin()
    alpha = value.coerceIn(0f, 1f)
    val scale = ENTER_SCALE + (1f - ENTER_SCALE) * value
    scaleX = scale
    scaleY = scale
    // Opening down, pills come from above; opening up, from below.
    translationY = (1f - value) * enterShiftPx * if (origin.pivotFractionY == 1f) 1f else -1f
    this.transformOrigin = origin
}

@Composable
private fun MenuPill(
    item: MenuItem,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val backdrop = LocalMetoOverlayBackdropState.current ?: LocalMetoBackdropState.current
    val isDark = colors.surface.luminance() < 0.5f
    val rim = remember(isDark, colors.outlineVariant) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (isDark) RIM_TOP_ALPHA_DARK else RIM_TOP_ALPHA_LIGHT),
                colors.outlineVariant.copy(alpha = RIM_BOTTOM_ALPHA),
            ),
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = colors.surfaceContainerHigh,
        // Labels over whatever is under the menu: fully diffused, like iOS menus.
        fullyBlurred = true,
        interactionSource = interactionSource,
    )
    // Liquid glass draws its own lit rim and answers a press itself: light gathers under the
    // finger. Menu rows do not swell on iOS, so there is no press scale here.
    val isLiquid = fill.kind == GlassKind.Liquid
    val rimModifier = if (isLiquid) Modifier else Modifier.border(width = RimWidth, brush = rim, shape = CircleShape)
    val label = if (item.labelRes != null) stringResource(item.labelRes) else item.labelText.orEmpty()
    val contentColor = if (item.isDestructive) colors.error else colors.onSurface

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = modifier
                .clip(CircleShape)
                .then(fill.modifier)
                .then(rimModifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = if (isLiquid) null else LocalIndication.current,
                    enabled = enabled && item.enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .heightIn(min = PillMinHeight)
                .padding(horizontal = PillHorizontalPadding)
                .alpha(if (item.enabled) 1f else DISABLED_ALPHA),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.icon != null) {
                Icon(painter = painterResource(item.icon), contentDescription = null, modifier = Modifier.size(IconSize))
                Spacer(Modifier.width(MetoSpacing.md))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Places the menu under the anchor (over it when it does not fit), lined up with the anchor edge
 * nearer to the window edge, inside the window margins. Reports where the menu grows from.
 */
private class MenuPositionProvider(
    private val offset: IntOffset,
    private val margin: IntOffset,
    private val onTransformOrigin: (TransformOrigin) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val alignRight = anchorBounds.center.x > windowSize.width / 2
        val preferredX = if (alignRight) {
            anchorBounds.right - offset.x - popupContentSize.width
        } else {
            anchorBounds.left + offset.x
        }
        val x = preferredX.coerceIn(margin.x, (windowSize.width - margin.x - popupContentSize.width).coerceAtLeast(margin.x))

        val below = anchorBounds.bottom + offset.y
        val above = anchorBounds.top - offset.y - popupContentSize.height
        val opensDown = below + popupContentSize.height <= windowSize.height - margin.y || above < margin.y
        val y = if (opensDown) {
            below.coerceAtMost((windowSize.height - margin.y - popupContentSize.height).coerceAtLeast(margin.y))
        } else {
            above
        }

        onTransformOrigin(TransformOrigin(if (alignRight) 1f else 0f, if (opensDown) 0f else 1f))
        return IntOffset(x, y)
    }
}

private const val STAGGER_MILLIS = 35L
private const val ENTER_SCALE = 0.8f
private const val DISABLED_ALPHA = 0.38f
private const val RIM_TOP_ALPHA_DARK = 0.28f
private const val RIM_TOP_ALPHA_LIGHT = 0.8f
private const val RIM_BOTTOM_ALPHA = 0.5f
private val EnterShift = 8.dp
private val RimWidth = 1.dp
private val PillMinHeight = 48.dp
private val PillMinWidth = 112.dp
private val PillMaxWidth = 280.dp
private val PillHorizontalPadding = 20.dp
private val IconSize = 20.dp
private val WindowMarginX = MetoSpacing.sm
private val WindowMarginY = 48.dp
