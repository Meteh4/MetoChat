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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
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
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.currentCoroutineContext

internal const val REVEAL_DURATION_MILLIS: Int = 420
internal const val STAR_ORIGIN_X_FRACTION: Float = 0.12f
internal const val STAR_ORIGIN_Y_FRACTION: Float = 0.14f
internal const val BAR_FLIP_VERTICAL_FRACTION: Float = 0.55f
internal val MaxTapOriginAge = 1_500.milliseconds

private const val RIM_PEAK_ALPHA = 0.24f
private const val MIN_VISIBLE_ALPHA = 0.005f
private val RimStrokeWidth = 1.5.dp

/**
 * Coordinates the GPU circular reveal when `MetoChat` switches themes (ADR 0035 §5).
 *
 * Two platform capture backends share the exact same [Animatable] clock, origin resolution, and
 * single-recomposition commit lifecycle:
 * - **iOS (`UIWindow` + `CAShapeLayer`):** captures the real Metal backing store of `UIWindow` via
 *   `drawViewHierarchyInRect` (including all `Haze` liquid-glass shaders and presented sheets) and
 *   drives a hardware even-odd `CAShapeLayer` mask at `60/120Hz` ProMotion.
 * - **Android / Desktop (`GraphicsLayer` planes):** captures root and `DialogWindowProvider`
 *   planes in parallel before switching `displayedDarkTheme` once, clipping each plane in
 *   `DrawScope` at display refresh rate.
 */
@Stable
public class ThemeTransitionController internal constructor(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    internal val planes = LinkedHashSet<TransitionPlaneHandle>()
    internal val progress = Animatable(0f)

    private var pendingTapOrigin: Offset? = null
    private var pendingTapMark: TimeMark? = null
    internal var activeNativeReveal: PlatformWindowRevealHandle? = null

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
        plane.clearSnapshot()
        planes.remove(plane)
    }

    internal fun finishReveal(disposeNativeOverlay: Boolean = true) {
        isRevealing = false
        barsDarkTheme = null
        revealMaxRadius = 0f
        if (disposeNativeOverlay) {
            activeNativeReveal?.dispose()
            activeNativeReveal = null
        }
        planes.forEach(TransitionPlaneHandle::clearSnapshot)
    }

    internal fun reset() {
        pendingTapOrigin = null
        pendingTapMark = null
        finishReveal(disposeNativeOverlay = true)
    }
}

/** Provides the active [ThemeTransitionController], or `null` inside standalone previews/tests. */
public val LocalThemeTransitionController: ProvidableCompositionLocal<ThemeTransitionController?> =
    staticCompositionLocalOf { null }

/**
 * Root host that wraps [MetoChatTheme] and orchestrates GPU circular-reveal theme transitions across
 * Android, iOS, and Desktop.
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
    val reduceMotion by rememberUpdatedState(rememberIsReduceMotionEnabled())
    val density by rememberUpdatedState(LocalDensity.current.density)
    val rimColor by rememberUpdatedState(
        if (darkTheme) DarkColorScheme.primary else LightColorScheme.primary,
    )

    DisposableEffect(controller) {
        onDispose { controller.reset() }
    }

    LaunchedEffect(darkTheme) {
        controller.runRevealTransition(
            previousDarkTheme = displayedDarkTheme,
            targetDarkTheme = darkTheme,
            reduceMotion = reduceMotion,
            density = density,
            rimColor = rimColor,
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
 * Registers one window surface (the root content plane, a modal bottom sheet, or an alert dialog)
 * with [LocalThemeTransitionController]. On iOS (`usesNativeWindowReveal == true`), renders
 * [content] directly with zero extra layer overhead because UIKit captures the whole `UIWindow`.
 */
@Composable
public fun MetoThemeTransitionPlane(
    modifier: Modifier = Modifier,
    clipShape: Shape? = null,
    content: @Composable () -> Unit,
) {
    val controller = LocalThemeTransitionController.current
    if (controller == null || usesNativeWindowReveal) {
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
    reduceMotion: Boolean,
    density: Float,
    rimColor: Color,
    onCommitDisplayedTheme: (Boolean) -> Unit,
) {
    val tapOrigin = consumeTapOrigin()
    val scaleFactor = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    if (targetDarkTheme == previousDarkTheme || reduceMotion || scaleFactor == 0f) {
        finishReveal()
        onCommitDisplayedTheme(targetDarkTheme)
        return
    }

    val setup = if (usesNativeWindowReveal) {
        prepareNativeReveal(tapOrigin = tapOrigin, density = density, rimColor = rimColor)
    } else {
        prepareComposePlanesReveal(tapOrigin = tapOrigin)
    }

    if (setup == null) {
        finishReveal()
        onCommitDisplayedTheme(targetDarkTheme)
        return
    }

    armAndRunSweep(
        setup = setup,
        previousDarkTheme = previousDarkTheme,
        targetDarkTheme = targetDarkTheme,
        onCommitDisplayedTheme = onCommitDisplayedTheme,
    )
}

private class RevealSetup(
    val originOnScreen: Offset,
    val boundsOnScreen: Rect,
    val maxRadius: Float,
    val nativeHandle: PlatformWindowRevealHandle?,
)

private fun ThemeTransitionController.prepareNativeReveal(
    tapOrigin: Offset?,
    density: Float,
    rimColor: Color,
): RevealSetup? {
    val handle = startPlatformWindowReveal(
        tapOriginOnScreenPx = tapOrigin,
        density = density,
        rimColor = rimColor,
    ) ?: return null
    activeNativeReveal = handle
    val bounds = Rect(
        offset = Offset.Zero,
        size = Size(handle.windowBoundsPxWidth, handle.windowBoundsPxHeight),
    )
    return RevealSetup(
        originOnScreen = handle.originOnScreenPx,
        boundsOnScreen = bounds,
        maxRadius = handle.maxRadiusPx,
        nativeHandle = handle,
    )
}

private suspend fun ThemeTransitionController.prepareComposePlanesReveal(
    tapOrigin: Offset?,
): RevealSetup? {
    val captured = captureAllPlanes()
    val bounds = unionScreenBounds()
    val origin = tapOrigin ?: bounds?.let(::starOriginIn)
    val maxRadius = if (captured && bounds != null && origin != null) {
        maxRevealRadius(originOnScreen = origin, boundsOnScreen = bounds)
    } else {
        0f
    }
    return if (bounds != null && origin != null && maxRadius > 0f) {
        RevealSetup(
            originOnScreen = origin,
            boundsOnScreen = bounds,
            maxRadius = maxRadius,
            nativeHandle = null,
        )
    } else {
        null
    }
}

private suspend fun ThemeTransitionController.armAndRunSweep(
    setup: RevealSetup,
    previousDarkTheme: Boolean,
    targetDarkTheme: Boolean,
    onCommitDisplayedTheme: (Boolean) -> Unit,
) {
    val barFlipFraction = barFlipProgressThreshold(
        originOnScreen = setup.originOnScreen,
        boundsOnScreen = setup.boundsOnScreen,
        maxRadius = setup.maxRadius,
    )
    revealOriginOnScreen = setup.originOnScreen
    revealMaxRadius = setup.maxRadius
    barsDarkTheme = previousDarkTheme
    progress.snapTo(0f)
    isRevealing = true
    onCommitDisplayedTheme(targetDarkTheme)

    // Let the single new-theme recomposition, layout, Haze blur pass, and Metal/Vulkan frame
    // presentation finish completely hidden behind the opaque t=0 snapshot before expanding.
    repeat(2) { withFrameNanos { } }

    var didFlipBars = false
    progress.animateTo(
        targetValue = 1f,
        animationSpec = tween(durationMillis = REVEAL_DURATION_MILLIS, easing = FastOutSlowInEasing),
    ) {
        setup.nativeHandle?.updateProgress(value)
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
        captured.forEach { (plane, result) ->
            if (result != null) {
                plane.installSnapshot(bitmap = result.first, capturedSize = result.second)
                anyCaptured = true
            } else {
                plane.clearSnapshot()
            }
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
        if (plane.snapshot != null && plane.capturedSize != dstSize) {
            plane.clearSnapshot()
        }
        val activeFrame = buildRevealFrameOrNull(plane, dstSize, controller, rimColor)
        if (activeFrame != null) {
            prepareClipPaths(paths = paths, frame = activeFrame, clipShape = clipShape)
        }
        plane.graphicsLayer.record(
            density = this,
            layoutDirection = layoutDirection,
            size = dstSize,
        ) {
            this@drawWithContent.drawContent()
            if (activeFrame != null) {
                drawClippedSnapshot(frame = activeFrame, paths = paths, hasOuterClip = clipShape != null)
            }
        }
        plane.hasRecordedFrame = true
        drawLayer(plane.graphicsLayer)
        if (activeFrame != null) {
            drawRevealRim(frame = activeFrame, paths = paths, hasOuterClip = clipShape != null)
        }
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

private fun buildRevealFrameOrNull(
    plane: TransitionPlaneHandle,
    dstSize: IntSize,
    controller: ThemeTransitionController,
    rimColor: Color,
): RevealFrame? {
    val snapshot = plane.snapshot
    return if (snapshot != null && controller.isRevealing) {
        RevealFrame(
            snapshot = snapshot,
            dstSize = dstSize,
            localCenter = controller.revealOriginOnScreen - plane.originOnScreen,
            radius = controller.currentRadiusPx,
            progress = controller.progressFraction,
            rimColor = rimColor,
        )
    } else {
        null
    }
}

private fun DrawScope.prepareClipPaths(
    paths: PlaneClipPaths,
    frame: RevealFrame,
    clipShape: Shape?,
) {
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
    }
}

private fun DrawScope.drawClippedSnapshot(
    frame: RevealFrame,
    paths: PlaneClipPaths,
    hasOuterClip: Boolean,
) {
    if (hasOuterClip) {
        clipPath(paths.outerShape) {
            clipPath(paths.revealOval, ClipOp.Difference) {
                drawImage(image = frame.snapshot, dstSize = frame.dstSize)
            }
        }
    } else {
        clipPath(paths.revealOval, ClipOp.Difference) {
            drawImage(image = frame.snapshot, dstSize = frame.dstSize)
        }
    }
}

private fun DrawScope.drawRevealRim(
    frame: RevealFrame,
    paths: PlaneClipPaths,
    hasOuterClip: Boolean,
) {
    if (frame.radius <= 0f) return
    val rimAlpha = RIM_PEAK_ALPHA * (1f - frame.progress.coerceIn(0f, 1f))
    if (rimAlpha <= MIN_VISIBLE_ALPHA) return
    if (hasOuterClip) {
        clipPath(paths.outerShape) {
            drawCircle(
                color = frame.rimColor.copy(alpha = rimAlpha),
                radius = frame.radius,
                center = frame.localCenter,
                style = Stroke(width = RimStrokeWidth.toPx()),
            )
        }
    } else {
        drawCircle(
            color = frame.rimColor.copy(alpha = rimAlpha),
            radius = frame.radius,
            center = frame.localCenter,
            style = Stroke(width = RimStrokeWidth.toPx()),
        )
    }
}

internal class TransitionPlaneHandle(
    val graphicsLayer: GraphicsLayer,
) {
    var originOnScreen: Offset = Offset.Zero
    var size: IntSize = IntSize.Zero
    var capturedSize: IntSize = IntSize.Zero
        private set
    var hasRecordedFrame: Boolean = false
    var snapshot: ImageBitmap? by mutableStateOf(null)
        private set

    val isCapturable: Boolean
        get() = hasRecordedFrame && size.width > 0 && size.height > 0

    fun installSnapshot(bitmap: ImageBitmap, capturedSize: IntSize) {
        snapshot = bitmap
        this.capturedSize = capturedSize
    }

    fun clearSnapshot() {
        snapshot = null
        capturedSize = IntSize.Zero
    }

    fun screenBoundsOrNull(): Rect? {
        if (size.width <= 0 || size.height <= 0) return null
        return Rect(
            offset = originOnScreen,
            size = Size(size.width.toFloat(), size.height.toFloat()),
        )
    }

    suspend fun captureSnapshot(): Pair<ImageBitmap, IntSize>? {
        val targetSize = size
        if (!isCapturable) return null
        val bitmap = runCatching { graphicsLayer.toImageBitmap() }
            .getOrNull()
            ?.takeIf { it.width > 0 && it.height > 0 }
        return bitmap?.let { it to targetSize }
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
