package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.attachment.PhotoLibraryAccess
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaUi
import kotlin.math.roundToInt
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Used until the keyboard has been open once (its height is not known before). */
private val DefaultPanelHeight = 280.dp
private val MinPanelHeight = 220.dp

/** Space around the recent-media box, and between the box and its contents. */
private val SectionMargin = MetoSpacing.sm
private val SectionPadding = MetoSpacing.sm

/** Recent media is now the only section in the lower panel. */
private const val RECENT_SECTION_START = 0
/** Close to the system keyboard's slide, which the panel replaces (an explicit spec, R-MOT-1). */
private const val ANIMATION_MILLIS = 250

/** How long to wait for the keyboard to take over before the panel closes on its own. */
private const val KEYBOARD_WAIT_MILLIS = 600L

/** Where the attachment panel under the composer is. */
internal enum class AttachPanelState {
    Closed,
    Open,

    /** The field took focus: the panel shrinks exactly as the keyboard grows, then closes. */
    YieldingToKeyboard,
}

/**
 * Recent photos from the device, opened from the composer in place of the keyboard, like other
 * messengers: it takes the keyboard's height, so the message list and field do not jump when one
 * replaces the other. Attachment choices live in the composer's glass header above this panel.
 *
 * - Opening while the keyboard is up: the panel is at full height at once and the keyboard
 *   slides away over it. Otherwise it slides in.
 * - [AttachPanelState.YieldingToKeyboard]: the keyboard slides in over the panel, which then
 *   reports [onYielded].
 * - Photos picked from the recent strip are taken on to the media editor with [onContinue].
 *
 * The height follows the keyboard in the layout phase only (no recomposition per frame).
 */
@Composable
internal fun AttachPanel(
    state: AttachPanelState,
    pickers: AttachmentPickers,
    recentMedia: RecentMediaUi,
    selectedRecentMedia: ImmutableList<String>,
    importingRecentMedia: ImmutableList<String>,
    photoAccess: PhotoLibraryAccess,
    onToggleRecentMedia: (id: String) -> Unit,
    onContinue: () -> Unit,
    onChosen: () -> Unit,
    onYielded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    val navigationBars = WindowInsets.navigationBars
    val progress = remember { Animatable(if (state == AttachPanelState.Closed) 0f else 1f) }
    // The keyboard's height above the navigation bar (the screen already sits above that bar).
    val keyboardHeight = { d: Density -> (ime.getBottom(d) - navigationBars.getBottom(d)).coerceAtLeast(0) }
    var fullKeyboardHeight by remember { mutableIntStateOf(0) }
    val currentOnYielded by rememberUpdatedState(onYielded)
    val defaultHeight = with(density) { DefaultPanelHeight.roundToPx() }
    val minHeight = with(density) { MinPanelHeight.roundToPx() }
    val panelHeight = { (if (fullKeyboardHeight > 0) fullKeyboardHeight else defaultHeight).coerceAtLeast(minHeight) }

    LaunchedEffect(ime, navigationBars, density) {
        snapshotFlow { keyboardHeight(density) }.collect { height ->
            if (height > fullKeyboardHeight) fullKeyboardHeight = height
        }
    }
    LaunchedEffect(state) {
        when (state) {
            AttachPanelState.Open -> if (keyboardHeight(density) > 0) {
                progress.snapTo(1f)
            } else {
                progress.animateTo(1f, tween(ANIMATION_MILLIS, easing = FastOutSlowInEasing))
            }
            AttachPanelState.Closed -> progress.animateTo(0f, tween(ANIMATION_MILLIS, easing = FastOutSlowInEasing))
            AttachPanelState.YieldingToKeyboard -> {
                val covered = withTimeoutOrNull(KEYBOARD_WAIT_MILLIS) {
                    snapshotFlow { keyboardHeight(density) >= panelHeight() }.first { it }
                }
                // Without a software keyboard (desktop, hardware keyboard) the panel slides away.
                if (covered == null) {
                    progress.animateTo(0f, tween(ANIMATION_MILLIS, easing = FastOutSlowInEasing))
                } else {
                    progress.snapTo(0f)
                }
                currentOnYielded()
            }
        }
    }

    // Derived: flips twice per open / close instead of recomposing every animation frame.
    val currentState by rememberUpdatedState(state)
    val isVisible by remember { derivedStateOf { currentState != AttachPanelState.Closed || progress.value > 0f } }
    if (!isVisible) return

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val full = panelHeight()
                val shown = ((full * progress.value).roundToInt() - keyboardHeight(this)).coerceAtLeast(0)
                val placeable = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                layout(placeable.width, shown.coerceIn(constraints.minHeight, constraints.maxHeight)) {
                    placeable.place(0, 0)
                }
            },
    ) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxSize()) {
            val gridState = rememberLazyGridState()
            LazyVerticalGrid(
                columns = GridCells.Adaptive(RecentMediaCellMinSize),
                state = gridState,
                horizontalArrangement = Arrangement.spacedBy(RecentMediaCellSpacing),
                verticalArrangement = Arrangement.spacedBy(RecentMediaCellSpacing),
                contentPadding = PaddingValues(SectionMargin + SectionPadding),
                modifier = Modifier
                    .fillMaxSize()
                    .sectionBoxes(
                        state = gridState,
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
            ) {
                recentMediaItems(
                    recent = recentMedia,
                    selected = selectedRecentMedia,
                    importing = importingRecentMedia,
                    access = photoAccess,
                    onToggle = onToggleRecentMedia,
                    onShowAll = {
                        onChosen()
                        pickers.pickMedia()
                    },
                )
            }
        }
        // Picked photos go on to the media editor; the panel closes behind it.
        AttachContinueButton(
            count = selectedRecentMedia.size,
            onClick = {
                onChosen()
                onContinue()
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(MetoSpacing.lg),
        )
    }
}

/**
 * Draws the rounded box behind the recent-media grid. Items scrolled partly out of view extend
 * the section past the edge. Reads the grid's layout while drawing only, so scrolling never
 * recomposes.
 */
private fun Modifier.sectionBoxes(state: LazyGridState, shape: Shape, color: Color): Modifier = drawBehind {
    val info = state.layoutInfo
    val items = info.visibleItemsInfo
    if (items.isEmpty()) return@drawBehind
    val padding = SectionPadding.toPx()
    val left = SectionMargin.toPx()
    val width = size.width - 2 * left
    // Item offsets start after the top content padding; the viewport starts before it.
    val shift = -info.viewportStartOffset.toFloat()
    val beyond = size.height

    fun drawBox(top: Float, bottom: Float) {
        if (bottom <= top || width <= 0f) return
        val outline = shape.createOutline(Size(width, bottom - top), layoutDirection, this)
        translate(left = left, top = top) { drawOutline(outline, color) }
    }

    val recent = items.filter { it.index >= RECENT_SECTION_START }
    if (recent.isNotEmpty()) {
        val top = if (recent.any { it.index == RECENT_SECTION_START }) {
            recent.minOf { it.offset.y } + shift - padding
        } else {
            -beyond
        }
        val bottom = if (recent.any { it.index == info.totalItemsCount - 1 }) {
            recent.maxOf { it.offset.y + it.size.height } + shift + padding
        } else {
            size.height + beyond
        }
        drawBox(top, bottom)
    }
}
