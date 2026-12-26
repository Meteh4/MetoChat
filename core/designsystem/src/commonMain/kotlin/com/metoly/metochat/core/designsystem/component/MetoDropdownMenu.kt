@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
import com.metoly.metochat.core.designsystem.decoration.GlassKind
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.LocalMetoOverlayBackdropState
import com.metoly.metochat.core.designsystem.decoration.glassFill
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds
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
 * Choosing an item closes the menu ([onDismissRequest]) and then runs the item's action; a
 * [header] pill (e.g. a strip of one-tap reactions) sits above the items and runs nothing itself.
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
 * @param maxWidth How wide the pills may grow before their content is cut: raise it for a header
 *   that is wider than a label.
 * @param header A pill shown above the items, laid out by the caller (a reaction strip and its
 *   "more" button, say). It is as wide as the widest pill and never takes the menu down by itself.
 */
@Composable
public fun MetoDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, MetoSpacing.xs),
    maxWidth: Dp = PillMaxWidth,
    header: (@Composable () -> Unit)? = null,
    content: MetoDropdownMenuScope.() -> Unit,
) {
    // Kept true until the closing animation ends, so the popup outlives `expanded`.
    var isShowing by remember { mutableStateOf(false) }
    // Message rows each host this menu, but almost all calls are collapsed. Avoid building the
    // item DSL, animation state and effect until it opens; an exiting popup remains composed.
    if (!expanded && !isShowing) return

    val items = MetoDropdownMenuScope().apply(content).items
    val motion = MaterialTheme.motionScheme
    val enterSpec = motion.fastSpatialSpec<Float>()
    val exitSpec = motion.fastEffectsSpec<Float>()
    // The header is the pill next to the anchor, so it takes part in the stagger.
    val pillCount = items.size + if (header == null) 0 else 1
    val progresses = remember(pillCount) { List(pillCount) { Animatable(0f) } }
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
                    delay((order * STAGGER_MILLIS).milliseconds)
                    progress.animateTo(1f, enterSpec)
                }
            }
        } else if (isShowing) {
            progresses.map { progress -> launch { progress.animateTo(0f, exitSpec) } }.joinAll()
            isShowing = false
        }
    }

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
        MetoDropdownMenuStack(
            items = items,
            header = header,
            progresses = progresses,
            enabled = expanded,
            enterShiftPx = enterShiftPx,
            transformOrigin = { transformOrigin },
            onItemClick = { item ->
                onDismissRequest()
                item.onClick()
            },
            modifier = modifier,
            maxWidth = maxWidth,
        )
    }
}

/**
 * The pills of [MetoDropdownMenu], without its window: what the menu looks like while it is open.
 */
@Composable
internal fun MetoDropdownMenuStack(
    items: List<MenuItem>,
    header: (@Composable () -> Unit)?,
    progresses: List<Animatable<Float, AnimationVector1D>>,
    enabled: Boolean,
    enterShiftPx: Float,
    transformOrigin: () -> TransformOrigin,
    onItemClick: (MenuItem) -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = PillMaxWidth,
) {
    val headerOffset = if (header == null) 0 else 1
    // Without a header every pill is as wide as the widest label. A header can hold a lazy row,
    // whose intrinsic width is not there to ask for, so with one the menu takes [maxWidth] and
    // the pills share it: the header's own minimum is drawn within the same stadium row.
    val width = if (header == null) {
        modifier.widthIn(min = PillMinWidth, max = maxWidth).width(IntrinsicSize.Max)
    } else {
        modifier.widthIn(min = PillMinWidth, max = maxWidth).width(maxWidth)
    }
    Column(
        modifier = width,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        if (header != null) {
            val progress = progresses.firstOrNull()
            if (progress != null) {
                MenuHeaderPill(
                    modifier = Modifier
                        .fillMaxWidth()
                        .popIn(progress, enterShiftPx, transformOrigin),
                    content = header,
                )
            }
        }
        items.forEachIndexed { index, item ->
            val progress = progresses.getOrNull(index + headerOffset) ?: return@forEachIndexed
            MenuPill(
                item = item,
                enabled = enabled,
                onClick = { onItemClick(item) },
                modifier = Modifier
                    .fillMaxWidth()
                    .popIn(progress, enterShiftPx, transformOrigin),
            )
        }
    }
}

/** The glass pill that hosts a [MetoDropdownMenu]'s header: one stadium, no ripple of its own. */
@Composable
private fun MenuHeaderPill(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val backdrop = LocalMetoOverlayBackdropState.current ?: LocalMetoBackdropState.current
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        fullyBlurred = true,
    )
    Box(modifier = modifier.clip(CircleShape).then(fill.modifier)) {
        content()
    }
}

/** Builds the items of a [MetoDropdownMenu]. */
public class MetoDropdownMenuScope internal constructor() {
    internal val items: MutableList<MenuItem> = mutableListOf()

    /** An item labeled with a string resource, and optionally explained by a quieter second line. */
    public fun item(
        label: StringResource,
        icon: DrawableResource? = null,
        isDestructive: Boolean = false,
        enabled: Boolean = true,
        supportingText: StringResource? = null,
        onClick: () -> Unit,
    ) {
        items += MenuItem(
            labelRes = label,
            labelText = null,
            icon = icon,
            isDestructive = isDestructive,
            enabled = enabled,
            supportingText = supportingText,
            onClick = onClick,
        )
    }

    /** An item labeled with a ready string, e.g. one carrying a name. */
    public fun item(
        label: String,
        icon: DrawableResource? = null,
        isDestructive: Boolean = false,
        enabled: Boolean = true,
        onClick: () -> Unit,
    ) {
        items += MenuItem(
            labelRes = null,
            labelText = label,
            icon = icon,
            isDestructive = isDestructive,
            enabled = enabled,
            supportingText = null,
            onClick = onClick,
        )
    }
}

@Immutable
internal class MenuItem(
    val labelRes: StringResource?,
    val labelText: String?,
    val icon: DrawableResource?,
    val isDestructive: Boolean,
    val enabled: Boolean,
    val supportingText: StringResource?,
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
    val interactionSource = remember { MutableInteractionSource() }
    val fill = glassFill(
        backdrop = backdrop,
        shape = CircleShape,
        opaqueColor = colors.surfaceContainerHigh,
        // Labels over whatever is under the menu: fully diffused, like iOS menus.
        fullyBlurred = true,
        interactionSource = interactionSource,
    )
    // Liquid glass answers a press itself: light gathers under the finger. Menu rows do not swell
    // on iOS, so there is no press scale here.
    val isLiquid = fill.kind == GlassKind.Liquid
    val label = if (item.labelRes != null) stringResource(item.labelRes) else item.labelText.orEmpty()
    val contentColor = if (item.isDestructive) colors.error else colors.onSurface

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Row(
            modifier = modifier
                .clip(CircleShape)
                .then(fill.modifier)
                .clickable(
                    interactionSource = interactionSource,
                    indication = if (isLiquid) null else LocalIndication.current,
                    enabled = enabled && item.enabled,
                    role = Role.Button,
                    onClick = onClick,
                )
                .heightIn(min = PillMinHeight)
                .padding(
                    start = PillHorizontalPadding,
                    end = PillHorizontalPadding,
                    top = if (item.supportingText == null) 0.dp else MetoSpacing.sm,
                    bottom = if (item.supportingText == null) 0.dp else MetoSpacing.sm,
                )
                .alpha(if (item.enabled) 1f else DISABLED_ALPHA),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.icon != null) {
                Icon(painter = painterResource(item.icon), contentDescription = null, modifier = Modifier.size(IconSize))
                Spacer(Modifier.width(MetoSpacing.md))
            }
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.supportingText?.let { reason ->
                    Text(
                        text = stringResource(reason),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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
    @Suppress("unused") // PopupPositionProvider contract requires layoutDirection.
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
private val EnterShift = 8.dp
private val PillMinHeight = 48.dp
private val PillMinWidth = 112.dp
private val PillMaxWidth = 280.dp
private val PillHorizontalPadding = 20.dp
private val IconSize = 20.dp
private val WindowMarginX = MetoSpacing.sm
private val WindowMarginY = 48.dp
