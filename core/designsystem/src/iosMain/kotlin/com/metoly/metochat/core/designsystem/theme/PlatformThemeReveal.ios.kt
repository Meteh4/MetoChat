@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlinx.cinterop.CValue
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRect
import platform.CoreGraphics.CGRectMake
import platform.QuartzCore.CAShapeLayer
import platform.QuartzCore.CATransaction
import platform.QuartzCore.kCAFillRuleEvenOdd
import platform.UIKit.UIBezierPath
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsImageRenderer
import platform.UIKit.UIImageView
import platform.UIKit.UIView
import platform.UIKit.UIWindow

private const val MIN_INITIAL_RADIUS_PT = 0.5
private const val RIM_STROKE_WIDTH_PT = 1.5
private const val RIM_PEAK_OPACITY = 0.24f

private var activeIosRevealOverlay: IosMultiWindowRevealHandle? = null

internal actual val usesNativeWindowReveal: Boolean = true

/**
 * Captures every visible `UIWindow` in the active scene (both the root `ComposeHostingViewController`
 * window and any separate `ModalBottomSheet` / `Dialog` overlay window above it) via zero-copy
 * `CARenderServer` surface replication (`snapshotViewAfterScreenUpdates(false)`, falling back to
 * `UIGraphicsImageRenderer`) and drives synchronized `CAShapeLayer` even-odd masks at `60/120Hz`.
 *
 * Why native UIKit instead of `SkiaGraphicsLayer.toImageBitmap()`:
 * On iOS, Skiko rasterizes `GraphicsLayer.toImageBitmap()` onto a CPU surface without a Metal
 * `DirectContext`, dropping GPU-backed `Haze` textures (`alpha = 0`). `snapshotViewAfterScreenUpdates`
 * references `CARenderServer`'s live Metal `IOSurface` directly — even with `CAMetalLayer.framebufferOnly`
 * enabled on physical iPhones — preserving all `Haze` blurs, `AVPlayerLayer` video, and modal sheets.
 */
internal actual fun startPlatformWindowReveal(
    tapOriginOnScreenPx: Offset?,
    density: Float,
    rimColor: Color,
): PlatformWindowRevealHandle? {
    val windows = findActiveIosWindows()
    val geometry = resolveScreenRevealGeometry(windows.firstOrNull(), tapOriginOnScreenPx, density)
    if (geometry == null) return null

    // Hide any in-flight rim stroke before snapshotting so rapid re-taps never bake a ring mark.
    val previousOverlay = activeIosRevealOverlay
    previousOverlay?.hideRimForCapture()

    val rimUiColor = UIColor.colorWithRed(
        red = rimColor.red.toDouble(),
        green = rimColor.green.toDouble(),
        blue = rimColor.blue.toDouble(),
        alpha = 1.0,
    )
    val slices = captureWindowSlices(
        windows = windows,
        originScreenPtX = geometry.originScreenPtX,
        originScreenPtY = geometry.originScreenPtY,
        rimUiColor = rimUiColor,
    )
    previousOverlay?.dispose()

    return slices.takeIf { it.isNotEmpty() }?.let { capturedSlices ->
        IosMultiWindowRevealHandle(
            slices = capturedSlices,
            originOnScreenPx = geometry.originOnScreenPx,
            windowBoundsPxWidth = geometry.windowBoundsPxWidth,
            windowBoundsPxHeight = geometry.windowBoundsPxHeight,
            maxRadiusPt = geometry.maxRadiusPt,
            maxRadiusPx = geometry.maxRadiusPx,
        ).also { handle -> activeIosRevealOverlay = handle }
    }
}

private data class IosRevealGeometry(
    val originScreenPtX: Double,
    val originScreenPtY: Double,
    val maxRadiusPt: Double,
    val originOnScreenPx: Offset,
    val windowBoundsPxWidth: Float,
    val windowBoundsPxHeight: Float,
    val maxRadiusPx: Float,
)

private fun resolveScreenRevealGeometry(
    primaryWindow: UIWindow?,
    tapOriginOnScreenPx: Offset?,
    density: Float,
): IosRevealGeometry? {
    val screenBounds = primaryWindow?.screen?.bounds ?: return null
    val screenWidthPt = screenBounds.useContents { size.width }
    val screenHeightPt = screenBounds.useContents { size.height }
    val safeDensity = density.coerceAtLeast(1f)
    val originPtX = tapOriginOnScreenPx
        ?.let { (it.x / safeDensity).toDouble().coerceIn(0.0, screenWidthPt) }
        ?: (screenWidthPt * STAR_ORIGIN_X_FRACTION)
    val originPtY = tapOriginOnScreenPx
        ?.let { (it.y / safeDensity).toDouble().coerceIn(0.0, screenHeightPt) }
        ?: (screenHeightPt * STAR_ORIGIN_Y_FRACTION)
    val maxRadiusPt = hypot(
        max(abs(originPtX), abs(screenWidthPt - originPtX)),
        max(abs(originPtY), abs(screenHeightPt - originPtY)),
    )
    val valid = screenWidthPt > 0.0 && screenHeightPt > 0.0 && maxRadiusPt > 0.0
    return if (valid) {
        IosRevealGeometry(
            originScreenPtX = originPtX,
            originScreenPtY = originPtY,
            maxRadiusPt = maxRadiusPt,
            originOnScreenPx = Offset(
                x = (originPtX * safeDensity).toFloat(),
                y = (originPtY * safeDensity).toFloat(),
            ),
            windowBoundsPxWidth = (screenWidthPt * safeDensity).toFloat(),
            windowBoundsPxHeight = (screenHeightPt * safeDensity).toFloat(),
            maxRadiusPx = (maxRadiusPt * safeDensity).toFloat(),
        )
    } else {
        null
    }
}

private fun captureWindowSlices(
    windows: List<UIWindow>,
    originScreenPtX: Double,
    originScreenPtY: Double,
    rimUiColor: UIColor,
): List<WindowSliceOverlay> {
    val captured = ArrayList<Pair<UIWindow, UIView>>(windows.size)
    for (window in windows) {
        val bounds = window.bounds
        val w = bounds.useContents { size.width }
        val h = bounds.useContents { size.height }
        if (w <= 0.0 || h <= 0.0) continue
        val snapshotView = window.snapshotViewAfterScreenUpdates(false)
            ?: captureFallbackImageView(window, bounds)
            ?: continue
        captured.add(window to snapshotView)
    }
    return captured.mapIndexed { index, (window, snapshotView) ->
        val isTopmost = index == captured.lastIndex
        val winOriginX = window.frame.useContents { origin.x }
        val winOriginY = window.frame.useContents { origin.y }
        WindowSliceOverlay(
            bounds = window.bounds,
            snapshotView = snapshotView,
            localCenterX = originScreenPtX - winOriginX,
            localCenterY = originScreenPtY - winOriginY,
            rimUiColor = if (isTopmost) rimUiColor else null,
        ).also { slice ->
            window.addSubview(slice.containerView)
        }
    }
}

private fun captureFallbackImageView(window: UIWindow, bounds: CValue<CGRect>): UIView? {
    val image = runCatching {
        UIGraphicsImageRenderer(bounds = bounds).imageWithActions { _ ->
            window.drawViewHierarchyInRect(bounds, afterScreenUpdates = false)
        }
    }.getOrNull() ?: return null
    return UIImageView(frame = bounds).apply { this.image = image }
}

private class WindowSliceOverlay(
    private val bounds: CValue<CGRect>,
    snapshotView: UIView,
    private val localCenterX: Double,
    private val localCenterY: Double,
    rimUiColor: UIColor?,
) {
    private val maskLayer = CAShapeLayer().apply {
        frame = bounds
        fillRule = kCAFillRuleEvenOdd
        path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
    }

    // Wrap `_UIReplicantView` inside a standard `UIView` so CoreAnimation masks a plain `CALayer`
    // rather than setting `.mask` directly on `_UIReplicantLayer`.
    private val maskedSnapshotHost = UIView(frame = bounds).apply {
        addSubview(snapshotView)
        layer.mask = maskLayer
    }

    private val rimLayer: CAShapeLayer? = rimUiColor?.let { color ->
        CAShapeLayer().apply {
            frame = bounds
            fillColor = UIColor.clearColor.CGColor
            strokeColor = color.CGColor
            lineWidth = RIM_STROKE_WIDTH_PT
            opacity = RIM_PEAK_OPACITY
            path = buildCirclePath(localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
        }
    }

    val containerView: UIView = UIView(frame = bounds).apply {
        userInteractionEnabled = false
        addSubview(maskedSnapshotHost)
        rimLayer?.let(layer::addSublayer)
    }

    fun update(radiusPt: Double, rimOpacity: Float) {
        maskLayer.path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, radiusPt).CGPath
        rimLayer?.let { rim ->
            rim.path = buildCirclePath(localCenterX, localCenterY, radiusPt).CGPath
            rim.opacity = rimOpacity
        }
    }

    fun hideRim() {
        rimLayer?.opacity = 0f
    }

    fun remove() {
        containerView.removeFromSuperview()
    }
}

private class IosMultiWindowRevealHandle(
    private val slices: List<WindowSliceOverlay>,
    override val originOnScreenPx: Offset,
    override val windowBoundsPxWidth: Float,
    override val windowBoundsPxHeight: Float,
    private val maxRadiusPt: Double,
    override val maxRadiusPx: Float,
) : PlatformWindowRevealHandle {

    override fun updateProgress(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val radiusPt = max(MIN_INITIAL_RADIUS_PT, maxRadiusPt * clamped.toDouble())
        val rimOpacity = RIM_PEAK_OPACITY * (1f - clamped)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        slices.forEach { slice -> slice.update(radiusPt = radiusPt, rimOpacity = rimOpacity) }
        CATransaction.commit()
    }

    fun hideRimForCapture() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        slices.forEach(WindowSliceOverlay::hideRim)
        CATransaction.commit()
    }

    override fun dispose() {
        slices.forEach(WindowSliceOverlay::remove)
        if (activeIosRevealOverlay === this) {
            activeIosRevealOverlay = null
        }
    }
}

private fun buildEvenOddMaskPath(
    bounds: CValue<CGRect>,
    centerX: Double,
    centerY: Double,
    radiusPt: Double,
): UIBezierPath {
    val path = UIBezierPath.bezierPathWithRect(bounds)
    path.appendPath(buildCirclePath(centerX, centerY, radiusPt))
    path.usesEvenOddFillRule = true
    return path
}

private fun buildCirclePath(
    centerX: Double,
    centerY: Double,
    radiusPt: Double,
): UIBezierPath = UIBezierPath.bezierPathWithOvalInRect(
    CGRectMake(
        centerX - radiusPt,
        centerY - radiusPt,
        radiusPt * 2.0,
        radiusPt * 2.0,
    ),
)
