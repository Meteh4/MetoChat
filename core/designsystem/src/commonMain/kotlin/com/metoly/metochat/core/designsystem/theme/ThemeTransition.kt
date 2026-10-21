@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

internal const val REVEAL_DURATION_MILLIS: Int = 420
internal const val STAR_ORIGIN_X_FRACTION: Float = 0.12f
internal const val STAR_ORIGIN_Y_FRACTION: Float = 0.14f
internal const val BAR_FLIP_VERTICAL_FRACTION: Float = 0.55f
internal val MaxTapOriginAge = 1_500.milliseconds

private const val RIM_PEAK_ALPHA = 0.24f
private const val MIN_VISIBLE_ALPHA = 0.005f
private val RimStrokeWidth = 1.5.dp

/**
 * Coordinates the multi-window GPU circular reveal when `MetoChat` switches themes (ADR 0035 §5).
 *
 * Both the root window (`App`) and any separate overlay window (`MetoGlassModalBottomSheet`)
 * register a [TransitionPlaneHandle] against this single shared clock:
 * 1. While the old theme is still drawn, every active plane captures its composited GPU
 *    [GraphicsLayer] into an [ImageBitmap] in parallel.
 * 2. The underlying theme switches in **one single recomposition** (`R-MOT-4`, `R-PERF-5`), never
 *    interpolating 36 `ColorScheme` slots per frame.
 * 3. Each plane erases its old snapshot outward from [revealOriginOnScreen] using
 *    [ClipOp.Difference] purely in the draw phase at native display refresh rate (`60/120Hz`),
 *    keeping touch input 100% live and interruptible throughout.
 */
@Stable
public class ThemeTransitionController internal constructor(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    internal val planes = LinkedHashSet<TransitionPlaneHandle>()
    internal val progress = Animatable(0f)

    private var pendingTapOrigin: Offset? = null
    private var pendingTapMark: TimeMark? = null

    internal var isRevealing: Boolean by mutableStateOf(false)

    /** Non-null only while a reveal wave is sweeping across the screen. */
    internal var barsDarkTheme: Boolean? by mutableStateOf(null)

    internal var revealOriginOnScreen: Offset by mutableStateOf(Offset.Zero)

    internal var revealMaxRadius: Float by mutableStateOf(0f)

    internal val progressFraction: Float
        get() = progress.value

    internal val currentRadiusPx: Float
        get() = revealMaxRadius * progress.value

    /**
     * Records the screen-space touch coordinate from which the upcoming theme switch wave should
     * radiate. Consumed once by [MetoThemeTransitionHost] when `darkTheme` changes.
     */
    public fun recordTapOrigin(originOnScreen: Offset) {
        if (originOnScreen != Offset.Unspecified) {
            pendingTapOrigin = originOnScreen
            pendingTapMark = timeSource.markNow()
        }
    }

    internal fun consumeTapOrigin(): Offset? {
        val origin = pendingTapOrigin
        val mark = pendingTapMark
        pendingTapOrigin = null
        pendingTapMark = null
        return if (origin != null && mark != null && mark.elapsedNow() <= MaxTapOriginAge) {
            origin
        } else {
            null
        }
    }

    internal fun registerPlane(plane: TransitionPlaneHandle) {
        planes.add(plane)
    }

    internal fun unregisterPlane(plane: TransitionPlaneHandle) {
        plane.snapshot = null
        planes.remove(plane)
    }

    internal fun finishReveal() {
        isRevealing = false
        barsDarkTheme = null
        revealMaxRadius = 0f
        planes.forEach { plane -> plane.snapshot = null }
    }

    internal fun reset() {
        pendingTapOrigin = null
        pendingTapMark = null
        finishReveal()
    }
}

/** Provides the active [ThemeTransitionController], or `null` inside standalone previews/tests. */
public val LocalThemeTransitionController: ProvidableCompositionLocal<ThemeTransitionController?> =
    staticCompositionLocalOf { null }

/**
 * Root host that wraps [MetoChatTheme] and orchestrates GPU circular-reveal theme transitions across
 * both the root window and any open modal glass sheets.
 */
@Composable
public fun MetoThemeTransitionHost(
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val controller = remember { ThemeTransitionController() }
    var displayedDarkTheme by remember { mutableStateOf(darkTheme) }

    DisposableEffect(controller) {
        onDispose { controller.reset() }
    }

    LaunchedEffect(darkTheme) {
        controller.runRevealTransition(
            previousDarkTheme = displayedDarkTheme,
            targetDarkTheme = darkTheme,
            onCommitDisplayedTheme = { next -> displayedDarkTheme = next },
        )
    }

    CompositionLocalProvider(LocalThemeTransitionController provides controller) {
        MetoChatTheme(darkTheme = displayedDarkTheme, dynamicColor = dynamicColor) {
            MetoThemeTransitionPlane(modifier = modifier, content = content)
        }
    }
}

/**
 * Registers one window surface (the root content plane or an overlay modal sheet) with
 * [LocalThemeTransitionController] so the reveal wave crosses window boundaries with sub-pixel
 * continuity. When no controller is provided, renders [content] with zero overhead.
 */
@Composable
public fun MetoThemeTransitionPlane(
    modifier: Modifier = Modifier,
    clipShape: Shape? = null,
    content: @Composable () -> Unit,
) {
    val controller = LocalThemeTransitionController.current
    if (controller == null) {
        Box(modifier = modifier) { content() }
    } else {
        val graphicsLayer = rememberGraphicsLayer()
        val plane = remember(graphicsLayer) { TransitionPlaneHandle(graphicsLayer) }
        val paths = remember { PlaneClipPaths() }
        val rimColor = MaterialTheme.colorScheme.primary

        DisposableEffect(controller, plane) {
            controller.registerPlane(plane)
            onDispose { controller.unregisterPlane(plane) }
        }

        Box(
            modifier = modifier
                .onGloballyPositioned { coordinates ->
                    if (coordinates.isAttached) {
                        plane.originOnScreen = coordinates.positionOnScreen()
                        plane.size = coordinates.size
                    }
                }
                .themeTransitionDraw(
                    plane = plane,
                    controller = controller,
                    paths = paths,
                    clipShape = clipShape,
                    rimColor = rimColor,
                ),
        ) {
            content()
        }
    }
}

private suspend fun ThemeTransitionController.runRevealTransition(
    previousDarkTheme: Boolean,
    targetDarkTheme: Boolean,
    onCommitDisplayedTheme: (Boolean) -> Unit,
) {
    if (targetDarkTheme == previousDarkTheme) {
        finishReveal()
        return
    }

    val tapOrigin = consumeTapOrigin()
    val captured = captureAllPlanes()
    val bounds = unionScreenBounds()
    val originOnScreen = tapOrigin ?: bounds?.let(::starOriginIn)
    val maxRadius = if (captured && bounds != null && originOnScreen != null) {
        maxRevealRadius(originOnScreen = originOnScreen, boundsOnScreen = bounds)
    } else {
        0f
    }

    if (bounds == null || originOnScreen == null || maxRadius <= 0f) {
        finishReveal()
        onCommitDisplayedTheme(targetDarkTheme)
        return
    }

    val barFlipFraction = barFlipProgressThreshold(
        originOnScreen = originOnScreen,
        boundsOnScreen = bounds,
        maxRadius = maxRadius,
    )
    revealOriginOnScreen = originOnScreen
    revealMaxRadius = maxRadius
    barsDarkTheme = previousDarkTheme
    progress.snapTo(0f)
    isRevealing = true
    onCommitDisplayedTheme(targetDarkTheme)

    var didFlipBars = false
    progress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = REVEAL_DURATION_MILLIS, easing = FastOutSlowInEasing),
    ) {
        if (!didFlipBars && value >= barFlipFraction) {
            didFlipBars = true
            barsDarkTheme = targetDarkTheme
        }
    }
    finishReveal()
}

private suspend fun ThemeTransitionController.captureAllPlanes(): Boolean = coroutineScope {
    val activePlanes = planes.filter { it.isCapturable }
    if (activePlanes.isEmpty()) {
        false
    } else {
        val captured = activePlanes.map { plane ->
            async { plane to plane.captureSnapshot() }
        }.awaitAll()
        var anyCaptured = false
        captured.forEach { (plane, bitmap) ->
            plane.snapshot = bitmap
            if (bitmap != null) anyCaptured = true
        }
        anyCaptured
    }
}

private fun ThemeTransitionController.unionScreenBounds(): Rect? {
    val rects = planes.mapNotNull { it.screenBoundsOrNull() }
    if (rects.isEmpty()) return null
    var left = rects[0].left
    var top = rects[0].top
    var right = rects[0].right
    var bottom = rects[0].bottom
    for (index in 1 until rects.size) {
        val rect = rects[index]
        left = min(left, rect.left)
        top = min(top, rect.top)
        right = max(right, rect.right)
        bottom = max(bottom, rect.bottom)
    }
    return Rect(left = left, top = top, right = right, bottom = bottom)
}

private fun starOriginIn(bounds: Rect): Offset = Offset(
    x = bounds.left + bounds.width * STAR_ORIGIN_X_FRACTION,
    y = bounds.top + bounds.height * STAR_ORIGIN_Y_FRACTION,
)

private fun Modifier.themeTransitionDraw(
    plane: TransitionPlaneHandle,
    controller: ThemeTransitionController,
    paths: PlaneClipPaths,
    clipShape: Shape?,
    rimColor: Color,
): Modifier = drawWithContent {
    val widthPx = size.width.roundToInt()
    val heightPx = size.height.roundToInt()
    if (widthPx <= 0 || heightPx <= 0) {
        drawContent()
    } else {
        val dstSize = IntSize(widthPx, heightPx)
        plane.graphicsLayer.record(
            density = this,
            layoutDirection = layoutDirection,
            size = dstSize,
        ) {
            this@drawWithContent.drawContent()
            if (plane.snapshot != null && controller.isRevealing) {
                drawPlaneRevealOverlay(
                    plane = plane,
                    dstSize = dstSize,
                    controller = controller,
                    paths = paths,
                    clipShape = clipShape,
                    rimColor = rimColor,
                )
            }
        }
        plane.hasRecordedFrame = true
        drawLayer(plane.graphicsLayer)
    }
}

private class PlaneClipPaths {
    val revealOval: Path = Path()
    val outerShape: Path = Path()
}

private class RevealFrame(
    val snapshot: ImageBitmap,
    val dstSize: IntSize,
    val localCenter: Offset,
    val radius: Float,
    val progress: Float,
    val rimColor: Color,
)

private fun DrawScope.drawPlaneRevealOverlay(
    plane: TransitionPlaneHandle,
    dstSize: IntSize,
    controller: ThemeTransitionController,
    paths: PlaneClipPaths,
    clipShape: Shape?,
    rimColor: Color,
) {
    val snapshot = plane.snapshot ?: return
    val frame = RevealFrame(
        snapshot = snapshot,
        dstSize = dstSize,
        localCenter = controller.revealOriginOnScreen - plane.originOnScreen,
        radius = controller.currentRadiusPx,
        progress = controller.progressFraction,
        rimColor = rimColor,
    )
    paths.revealOval.reset()
    if (frame.radius > 0f) {
        paths.revealOval.addOval(Rect(center = frame.localCenter, radius = frame.radius))
    }
    if (clipShape != null) {
        paths.outerShape.reset()
        paths.outerShape.addOutline(
            clipShape.createOutline(
                size = Size(size.width, size.height),
                layoutDirection = layoutDirection,
                density = this,
            ),
        )
        clipPath(paths.outerShape) {
            drawClippedSnapshotAndRim(frame = frame, revealClipPath = paths.revealOval)
        }
    } else {
        drawClippedSnapshotAndRim(frame = frame, revealClipPath = paths.revealOval)
    }
}

private fun DrawScope.drawClippedSnapshotAndRim(
    frame: RevealFrame,
    revealClipPath: Path,
) {
    clipPath(revealClipPath, ClipOp.Difference) {
        drawImage(
            image = frame.snapshot,
            dstSize = frame.dstSize,
        )
    }
    if (frame.radius > 0f) {
        val rimAlpha = RIM_PEAK_ALPHA * (1f - frame.progress.coerceIn(0f, 1f))
        if (rimAlpha > MIN_VISIBLE_ALPHA) {
            drawCircle(
                color = frame.rimColor.copy(alpha = rimAlpha),
                radius = frame.radius,
                center = frame.localCenter,
                style = Stroke(width = RimStrokeWidth.toPx()),
            )
        }
    }
}

internal class TransitionPlaneHandle(
    val graphicsLayer: GraphicsLayer,
) {
    var originOnScreen: Offset = Offset.Zero
    var size: IntSize = IntSize.Zero
    var hasRecordedFrame: Boolean = false
    var snapshot: ImageBitmap? by mutableStateOf(null)

    val isCapturable: Boolean
        get() = hasRecordedFrame && size.width > 0 && size.height > 0

    fun screenBoundsOrNull(): Rect? {
        if (size.width <= 0 || size.height <= 0) return null
        return Rect(
            offset = originOnScreen,
            size = Size(size.width.toFloat(), size.height.toFloat()),
        )
    }

    suspend fun captureSnapshot(): ImageBitmap? {
        if (!isCapturable) return null
        return runCatching { graphicsLayer.toImageBitmap() }
            .getOrNull()
            ?.takeIf { it.width > 0 && it.height > 0 }
    }
}

/** Exact Euclidean distance from [originOnScreen] to the furthest corner of [boundsOnScreen]. */
internal fun maxRevealRadius(originOnScreen: Offset, boundsOnScreen: Rect): Float {
    val dx = max(
        abs(originOnScreen.x - boundsOnScreen.left),
        abs(originOnScreen.x - boundsOnScreen.right),
    )
    val dy = max(
        abs(originOnScreen.y - boundsOnScreen.top),
        abs(originOnScreen.y - boundsOnScreen.bottom),
    )
    return hypot(dx, dy)
}

/**
 * Progress fraction (`0f..1f`) at which the expanding wave has swept past the nearer system bar and
 * crossed more than halfway to the opposite edge, flipping status/navigation bar contrast cleanly.
 */
internal fun barFlipProgressThreshold(
    originOnScreen: Offset,
    boundsOnScreen: Rect,
    maxRadius: Float,
): Float {
    if (maxRadius <= 0f) return 0f
    val verticalSpan = max(
        abs(originOnScreen.y - boundsOnScreen.top),
        abs(boundsOnScreen.bottom - originOnScreen.y),
    )
    return ((verticalSpan * BAR_FLIP_VERTICAL_FRACTION) / maxRadius).coerceIn(0f, 1f)
}
