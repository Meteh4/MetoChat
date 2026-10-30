@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "TooManyFunctions")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val REVEAL_DURATION_MILLIS: Int = 420
internal const val STAR_ORIGIN_X_FRACTION: Float = 0.12f
internal const val STAR_ORIGIN_Y_FRACTION: Float = 0.14f
internal const val BAR_FLIP_VERTICAL_FRACTION: Float = 0.55f
internal val MaxTapOriginAge = 1_500.milliseconds

private const val MIN_INITIAL_RADIUS_PX = 0.5f
private const val RIM_PEAK_ALPHA = 0.24f
private const val MIN_VISIBLE_ALPHA = 0.005f
private val OrphanPreArmCleanupDelay = 500.milliseconds
private val PlaneCaptureTimeout = 250.milliseconds
private val RimStrokeWidth = 1.5.dp

/**
 * Coordinates zero-blink GPU circular reveals when `MetoChat` switches themes (ADR 0035 §5).
 *
 * Eliminates pre-animation blinks across all three platforms:
 * - **Window appearance gating:** [PlatformThemeOverrideEffect] is held on the old theme until the
 *   wave crosses [barFlipProgressThreshold], preventing status bar / `UIWindow` chrome from
 *   flipping 1 frame ahead of snapshot capture.
 * - **iOS (`UIWindow` + `CAShapeLayer`):** latches every window's `IOSurface` synchronously inside
 *   `SideEffect` **before `Frame 0` draws**, masking overlay sheets (`inner` + `outer`) with zero
 *   double-scrim alpha.
 * - **Android / Desktop (`GraphicsLayer` planes):** freezes `Frame 0` on `Frame -1`'s recorded GPU
 *   display list while `toImageBitmap()` completes on the RenderThread, then clips live content to
 *   `ClipOp.Intersect` and snapshot content to `ClipOp.Difference` so translucent glass sheets
 *   never double-composite.
 */
@Stable
public class ThemeTransitionController internal constructor(
    private val timeSource: TimeSource = TimeSource.Monotonic,
) {

    internal val planes = LinkedHashSet<TransitionPlaneHandle>()

    private var pendingTapOrigin: Offset? = null
    private var pendingTapMark: TimeMark? = null
    private var preArmJob: Job? = null
    internal var hostScope: CoroutineScope? = null
    internal var hostDisplayedDarkTheme: Boolean = false
    internal var hostDensity: Float = 1f
    internal var hostReduceMotion: Boolean = false
    internal var isPreArmedWaitingForCommit: Boolean = false
    internal var activeNativeReveal: PlatformWindowRevealHandle? = null
    internal var armedBarFlipFraction: Float = 0f
    private var preCapturedComposeSetup: RevealSetup? = null

    internal var isPendingCapture: Boolean by mutableStateOf(false)
    internal var isRevealing: Boolean by mutableStateOf(false)
    internal var progressFraction: Float by mutableFloatStateOf(0f)

    /** Non-null only while a reveal wave is sweeping across the screen. */
    internal var barsDarkTheme: Boolean? by mutableStateOf(null)

    internal var revealOriginOnScreen: Offset by mutableStateOf(Offset.Zero)
    internal var revealMaxRadius: Float by mutableStateOf(0f)

    internal val currentRadiusPx: Float
        get() = max(MIN_INITIAL_RADIUS_PX, revealMaxRadius * progressFraction)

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

    /**
     * Captures the current window surfaces **before** [onCommitSelection] mutates preference
     * state, so the root and any modal sheets start the reveal from the same old-theme frame.
     * iOS uses a native window curtain; Android and Desktop capture Compose planes.
     */
    public fun dispatchThemeSelection(
        originOnScreen: Offset?,
        onCommitSelection: () -> Unit,
    ) {
        if (originOnScreen != null && originOnScreen != Offset.Unspecified) {
            recordTapOrigin(originOnScreen)
        }
        val scope = hostScope
        if (scope == null || hostReduceMotion) {
            onCommitSelection()
            return
        }
        if (!usesNativeWindowReveal) {
            // The sheet's selection and the root theme are collected independently. Freeze and
            // capture all windows before changing either, otherwise Android can snapshot a hybrid
            // frame with the new selection already visible on the old theme.
            if (isRevealing) {
                onCommitSelection()
            } else {
                preArmComposeSelection(scope, onCommitSelection)
            }
            return
        }
        preArmJob?.cancel()
        val upcomingRim = if (!hostDisplayedDarkTheme) {
            DarkColorScheme.primary
        } else {
            LightColorScheme.primary
        }
        val needsReadbackFrame = primePlatformRevealReadback()
        val syncArmed = !needsReadbackFrame && armNativeRevealSynchronously(
            previousDarkTheme = hostDisplayedDarkTheme,
            density = hostDensity,
            rimColor = upcomingRim,
        )
        if (!needsReadbackFrame && !syncArmed) {
            onCommitSelection()
            return
        }
        isPreArmedWaitingForCommit = true
        preArmJob = scope.launch {
            runPreArmedCommitSequence(
                needsReadbackFrame = needsReadbackFrame,
                upcomingRim = upcomingRim,
                onCommitSelection = onCommitSelection,
            )
        }
    }

    private fun preArmComposeSelection(scope: CoroutineScope, onCommitSelection: () -> Unit) {
        preArmJob?.cancel()
        finishReveal()
        isPreArmedWaitingForCommit = true
        isPendingCapture = true
        val origin = consumeTapOrigin()
        preArmJob = scope.launch {
            val setup = withTimeoutOrNull(PlaneCaptureTimeout) { prepareComposePlanesReveal(tapOrigin = origin) }
            if (setup == null) {
                // A missing/slow window must never keep the picker frozen or lose the selection.
                finishReveal()
                origin?.let(::recordTapOrigin)
                onCommitSelection()
                return@launch
            }
            preCapturedComposeSetup = setup
            onCommitSelection()
            // System may resolve to the already displayed theme, or the preference write may fail.
            // In either case do not leave an invisible curtain holding stale content indefinitely.
            delay(OrphanPreArmCleanupDelay)
            if (isPreArmedWaitingForCommit) finishReveal()
        }
    }

    internal fun claimPreCapturedComposeSetup(): RevealSetup? {
        val setup = preCapturedComposeSetup
        if (!isPreArmedWaitingForCommit || setup == null) return null
        claimPreArmedCurtain()
        preCapturedComposeSetup = null
        return setup
    }

    private suspend fun runPreArmedCommitSequence(
        needsReadbackFrame: Boolean,
        upcomingRim: Color,
        onCommitSelection: () -> Unit,
    ) {
        var ready = true
        if (needsReadbackFrame) {
            // Let Skia present one readable drawable (`framebufferOnly = false`) in the OLD theme.
            withFrameNanos { }
            ready = armNativeRevealSynchronously(
                previousDarkTheme = hostDisplayedDarkTheme,
                density = hostDensity,
                rimColor = upcomingRim,
            )
        }
        if (ready) {
            // Scan out the independent opaque `UIImage` curtain for 2 VSyncs (~16ms) BEFORE
            // mutating any ViewModel/DataStore state in `CAMetalLayer`.
            repeat(2) { withFrameNanos { } }
        } else {
            isPreArmedWaitingForCommit = false
        }
        onCommitSelection()
        if (ready) {
            delay(OrphanPreArmCleanupDelay)
            if (isPreArmedWaitingForCommit) {
                finishReveal()
            }
        }
    }

    internal fun claimPreArmedCurtain(): Boolean {
        val claimed = isPreArmedWaitingForCommit
        isPreArmedWaitingForCommit = false
        preArmJob?.cancel()
        preArmJob = null
        return claimed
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
        isPreArmedWaitingForCommit = false
        isPendingCapture = false
        preCapturedComposeSetup = null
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
        preArmJob?.cancel()
        preArmJob = null
        hostScope = null
        pendingTapOrigin = null
        pendingTapMark = null
        finishReveal(disposeNativeOverlay = true)
    }
}

/** Provides the active [ThemeTransitionController], or `null` inside standalone previews/tests. */
public val LocalThemeTransitionController: ProvidableCompositionLocal<ThemeTransitionController?> =
    staticCompositionLocalOf { null }

/**
 * Root host that wraps [MetoChatTheme] and orchestrates zero-blink GPU circular-reveal theme
 * transitions across Android, iOS, and Desktop.
 */
@Composable
public fun MetoThemeTransitionHost(
    darkTheme: Boolean,
    modifier: Modifier = Modifier,
    darkThemeOverride: Boolean? = null,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val controller = remember { ThemeTransitionController() }
    val hostScope = rememberCoroutineScope()
    val hostState = remember { HostThemeDisplayState(darkTheme, darkThemeOverride) }
    val reduceMotion = rememberIsReduceMotionEnabled()
    val density = LocalDensity.current.density
    val rimColor = if (darkTheme) DarkColorScheme.primary else LightColorScheme.primary
    val request = RevealRequest(darkTheme, darkThemeOverride, reduceMotion, density, rimColor)

    controller.hostScope = hostScope
    controller.hostDisplayedDarkTheme = hostState.displayedDarkTheme
    controller.hostDensity = density
    controller.hostReduceMotion = reduceMotion

    // On Android/Desktop, freeze plane draw on Frame -1's display list while toImageBitmap() runs.
    if (!usesNativeWindowReveal) {
        controller.isPendingCapture = !reduceMotion &&
            (controller.isPreArmedWaitingForCommit || darkTheme != hostState.displayedDarkTheme)
    }

    PlatformThemeOverrideEffect(darkThemeOverride = hostState.displayedOverride)

    DisposableEffect(controller) {
        onDispose { controller.reset() }
    }

    LaunchedEffect(request.darkTheme, request.darkThemeOverride) {
        if (usesNativeWindowReveal) {
            controller.runIosWindowTransition(state = hostState, req = request)
        } else {
            controller.runComposePlaneTransition(state = hostState, req = request)
        }
    }

    CompositionLocalProvider(LocalThemeTransitionController provides controller) {
        MetoChatTheme(darkTheme = hostState.displayedDarkTheme, dynamicColor = dynamicColor) {
            MetoThemeTransitionPlane(modifier = modifier, content = content)
        }
    }
}

private class HostThemeDisplayState(
    initialDarkTheme: Boolean,
    initialOverride: Boolean?,
) {
    var displayedDarkTheme: Boolean by mutableStateOf(initialDarkTheme)
    var displayedOverride: Boolean? by mutableStateOf(initialOverride)
}

private class RevealRequest(
    val darkTheme: Boolean,
    val darkThemeOverride: Boolean?,
    val reduceMotion: Boolean,
    val density: Float,
    val rimColor: Color,
)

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
                    clipShape = clipShape,
                    rimColor = rimColor,
                ),
        ) {
            content()
        }
    }
}

private fun ThemeTransitionController.armNativeRevealSynchronously(
    previousDarkTheme: Boolean,
    density: Float,
    rimColor: Color,
): Boolean {
    val handle = startPlatformWindowReveal(
        tapOriginOnScreenPx = consumeTapOrigin(),
        density = density,
        rimColor = rimColor,
    ) ?: return false
    activeNativeReveal = handle
    val bounds = Rect(
        offset = Offset.Zero,
        size = Size(handle.windowBoundsPxWidth, handle.windowBoundsPxHeight),
    )
    armedBarFlipFraction = barFlipProgressThreshold(
        originOnScreen = handle.originOnScreenPx,
        boundsOnScreen = bounds,
        maxRadius = handle.maxRadiusPx,
    )
    revealOriginOnScreen = handle.originOnScreenPx
    revealMaxRadius = handle.maxRadiusPx
    barsDarkTheme = previousDarkTheme
    progressFraction = 0f
    isRevealing = true
    return true
}

private suspend fun ThemeTransitionController.runIosWindowTransition(
    state: HostThemeDisplayState,
    req: RevealRequest,
) {
    val usedPreArmed = claimPreArmedCurtain()
    val scaleFactor = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val skipReveal = req.darkTheme == state.displayedDarkTheme || req.reduceMotion || scaleFactor == 0f
    val handle = if (skipReveal) {
        null
    } else if (usedPreArmed) {
        activeNativeReveal
    } else {
        if (primePlatformRevealReadback()) {
            withFrameNanos { }
        }
        val armed = armNativeRevealSynchronously(
            previousDarkTheme = state.displayedDarkTheme,
            density = req.density,
            rimColor = req.rimColor,
        )
        if (armed) activeNativeReveal else null
    }
    if (handle == null) {
        finishReveal()
        state.displayedOverride = req.darkThemeOverride
        state.displayedDarkTheme = req.darkTheme
        return
    }

    if (!usedPreArmed) {
        // OS Control Center toggle without a prior tap: scan out the independent `UIImage` curtain first.
        repeat(2) { withFrameNanos { } }
    }
    state.displayedOverride = req.darkThemeOverride
    state.displayedDarkTheme = req.darkTheme

    // Let CAMetalLayer render & present the new theme + icon + label invisibly behind the curtain.
    repeat(3) { withFrameNanos { } }
    runSweepAnimation(
        barFlipFraction = armedBarFlipFraction,
        nativeHandle = handle,
        state = state,
        req = req,
    )
}

private suspend fun ThemeTransitionController.runComposePlaneTransition(
    state: HostThemeDisplayState,
    req: RevealRequest,
) {
    val preCaptured = claimPreCapturedComposeSetup()
    val tapOrigin = consumeTapOrigin()
    val scaleFactor = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    val skipReveal = req.darkTheme == state.displayedDarkTheme || req.reduceMotion || scaleFactor == 0f
    val setup = if (skipReveal) {
        null
    } else {
        try {
            preCaptured?.takeIf { hasValidPlaneSnapshots() } ?: withTimeoutOrNull(PlaneCaptureTimeout) {
                prepareComposePlanesReveal(tapOrigin = tapOrigin ?: preCaptured?.originOnScreen)
            }
        } finally {
            isPendingCapture = false
        }
    }

    if (setup == null) {
        finishReveal()
        state.displayedOverride = req.darkThemeOverride
        state.displayedDarkTheme = req.darkTheme
        return
    }

    revealOriginOnScreen = setup.originOnScreen
    revealMaxRadius = setup.maxRadius
    barsDarkTheme = state.displayedDarkTheme
    progressFraction = 0f
    isRevealing = true
    state.displayedDarkTheme = req.darkTheme

    // Pre-warm the new-theme Compose + Haze draw tree for one hidden VSync before sweeping.
    withFrameNanos { }
    runSweepAnimation(
        barFlipFraction = barFlipProgressThreshold(
            originOnScreen = setup.originOnScreen,
            boundsOnScreen = setup.boundsOnScreen,
            maxRadius = setup.maxRadius,
        ),
        nativeHandle = null,
        state = state,
        req = req,
    )
}

private suspend fun ThemeTransitionController.runSweepAnimation(
    barFlipFraction: Float,
    nativeHandle: PlatformWindowRevealHandle?,
    state: HostThemeDisplayState,
    req: RevealRequest,
) {
    var didFlipBars = false
    animate(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = tween(durationMillis = REVEAL_DURATION_MILLIS, easing = FastOutSlowInEasing),
    ) { value, _ ->
        progressFraction = value
        nativeHandle?.updateProgress(value)
        if (!didFlipBars && value >= barFlipFraction) {
            didFlipBars = true
            barsDarkTheme = req.darkTheme
            if (state.displayedOverride != req.darkThemeOverride) {
                state.displayedOverride = req.darkThemeOverride
            }
        }
    }
    state.displayedOverride = req.darkThemeOverride
    finishReveal()
}

internal class RevealSetup(
    val originOnScreen: Offset,
    val boundsOnScreen: Rect,
    val maxRadius: Float,
)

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
        )
    } else {
        null
    }
}

private fun ThemeTransitionController.hasValidPlaneSnapshots(): Boolean =
    planes.isNotEmpty() && planes.all { plane ->
        plane.isCapturable && plane.snapshot != null && plane.capturedSize == plane.size
    }

private suspend fun ThemeTransitionController.captureAllPlanes(): Boolean = coroutineScope {
    val activePlanes = planes.toList()
    // A partial capture makes one window change instantly while another reveals. Prefer a clean
    // immediate switch when a newly opened sheet is not ready or any readback fails.
    if (activePlanes.isEmpty() || activePlanes.any { !it.isCapturable }) return@coroutineScope false
    val captured = activePlanes.map { plane ->
        async { plane to plane.captureSnapshot() }
    }.awaitAll()
    val complete = activePlanes.size == planes.size && activePlanes.all { it in planes } &&
        captured.all { (plane, result) -> result != null && result.second == plane.size }
    if (!complete) {
        activePlanes.forEach(TransitionPlaneHandle::clearSnapshot)
        return@coroutineScope false
    }
    captured.forEach { (plane, result) ->
        checkNotNull(result)
        plane.installSnapshot(bitmap = result.first, capturedSize = result.second)
    }
    true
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
    clipShape: Shape?,
    rimColor: Color,
): Modifier = drawWithContent {
    val paths = plane.paths
    val widthPx = size.width.roundToInt()
    val heightPx = size.height.roundToInt()
    if (widthPx <= 0 || heightPx <= 0) {
        drawContent()
    } else if (controller.isPendingCapture && plane.hasRecordedFrame) {
        // Re-present Frame -1's exact GPU display list without recording over it while
        // toImageBitmap() runs on the RenderThread — zero hybrid pre-animation blink.
        drawLayer(plane.graphicsLayer)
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
            if (activeFrame == null) {
                this@drawWithContent.drawContent()
            } else {
                // Complementary partition: live new theme strictly INSIDE the circle, old snapshot
                // strictly OUTSIDE the circle — zero double-alpha flash on translucent glass sheets.
                clipPath(paths.revealOval, ClipOp.Intersect) {
                    this@drawWithContent.drawContent()
                }
                drawClippedSnapshot(
                    frame = activeFrame,
                    paths = paths,
                    hasOuterClip = clipShape != null,
                )
            }
        }
        plane.hasRecordedFrame = true
        drawLayer(plane.graphicsLayer)
        if (activeFrame != null) {
            drawRevealRim(frame = activeFrame, paths = paths, hasOuterClip = clipShape != null)
        }
    }
}

internal class PlaneClipPaths {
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
    val paths: PlaneClipPaths = PlaneClipPaths()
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
