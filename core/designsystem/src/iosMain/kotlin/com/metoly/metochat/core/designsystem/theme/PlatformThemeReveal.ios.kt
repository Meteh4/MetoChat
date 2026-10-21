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
private const val WARMUP_OVERLAY_OPACITY = 0.004f

private var activeIosRevealOverlay: IosMultiWindowRevealHandle? = null

internal actual val usesNativeWindowReveal: Boolean = true

/**
 * Captures every visible `UIWindow` in the active scene synchronously before `Frame 0` draws any
 * new-theme pixel and flushes a complementary pair of `CAShapeLayer` masks to `CARenderServer`:
 * - **Outside the circle (`kCAFillRuleEvenOdd`):** the zero-copy `snapshotViewAfterScreenUpdates`
 *   slice of the previous theme (`100%` of the old frame).
 * - **Inside the circle (`kCAFillRuleNonZero` on translucent overlay windows):** the live
 *   `ModalBottomSheet` / `Dialog` `rootViewController.view` so its `32%` scrim and `72%` frosted
 *   glass are **never** stacked twice at `t = 0ms` (eliminating any pre-animation blink).
 */
internal actual fun startPlatformWindowReveal(
    tapOriginOnScreenPx: Offset?,
    density: Float,
    rimColor: Color,
): PlatformWindowRevealHandle? {
    val windows = findActiveIosWindows()
    val geometry = resolveScreenRevealGeometry(windows.firstOrNull(), tapOriginOnScreenPx, density)
        ?: return null

    // Flush rim opacity = 0 to WindowServer before replicating any in-flight mid-wave screen.
    val previousOverlay = activeIosRevealOverlay
    previousOverlay?.hideRimForCapture()

    val capturedSnapshots = captureRawWindowSnapshots(windows)
    previousOverlay?.dispose()

    return capturedSnapshots.takeIf { it.isNotEmpty() }?.let { snapshots ->
        val rimUiColor = UIColor.colorWithRed(
            red = rimColor.red.toDouble(),
            green = rimColor.green.toDouble(),
            blue = rimColor.blue.toDouble(),
            alpha = 1.0,
        )
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        val slices = attachWindowSlices(
            captured = snapshots,
            originScreenPtX = geometry.originScreenPtX,
            originScreenPtY = geometry.originScreenPtY,
            rimUiColor = rimUiColor,
        )
        CATransaction.commit()
        // Latch every replicant slot in CARenderServer immediately before new-theme composition starts.
        CATransaction.flush()

        IosMultiWindowRevealHandle(
            slices = slices,
            geometry = geometry,
        ).also { handle -> activeIosRevealOverlay = handle }
    }
}

private class IosRevealGeometry(
    val originPt: Offset,
    val maxRadiusPt: Double,
    val originOnScreenPx: Offset,
    val windowBoundsPx: Offset,
    val maxRadiusPx: Float,
) {
    val originScreenPtX: Double get() = originPt.x.toDouble()
    val originScreenPtY: Double get() = originPt.y.toDouble()
}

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
            originPt = Offset(originPtX.toFloat(), originPtY.toFloat()),
            maxRadiusPt = maxRadiusPt,
            originOnScreenPx = Offset(
                x = (originPtX * safeDensity).toFloat(),
                y = (originPtY * safeDensity).toFloat(),
            ),
            windowBoundsPx = Offset(
                x = (screenWidthPt * safeDensity).toFloat(),
                y = (screenHeightPt * safeDensity).toFloat(),
            ),
            maxRadiusPx = (maxRadiusPt * safeDensity).toFloat(),
        )
    } else {
        null
    }
}

private fun captureRawWindowSnapshots(windows: List<UIWindow>): List<Pair<UIWindow, UIView>> {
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
    return captured
}

private fun attachWindowSlices(
    captured: List<Pair<UIWindow, UIView>>,
    originScreenPtX: Double,
    originScreenPtY: Double,
    rimUiColor: UIColor,
): List<WindowSliceOverlay> = captured.mapIndexed { index, (window, snapshotView) ->
    val isTopmost = index == captured.lastIndex
    val liveOverlayViews = if (index > 0) {
        window.subviews.mapNotNull { sub ->
            (sub as? UIView)?.takeIf { it.tag != IOS_COMPOSITOR_ANCHOR_TAG }
        }
    } else {
        emptyList()
    }
    val winOriginX = window.frame.useContents { origin.x }
    val winOriginY = window.frame.useContents { origin.y }
    WindowSliceOverlay(
        bounds = window.bounds,
        snapshotView = snapshotView,
        liveOverlayViews = liveOverlayViews,
        localCenterX = originScreenPtX - winOriginX,
        localCenterY = originScreenPtY - winOriginY,
        rimUiColor = if (isTopmost) rimUiColor else null,
    ).also { slice ->
        window.addSubview(slice.containerView)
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
    private val liveOverlayViews: List<UIView>,
    private val localCenterX: Double,
    private val localCenterY: Double,
    rimUiColor: UIColor?,
) {
    private val outerMaskLayer = CAShapeLayer().apply {
        frame = bounds
        fillRule = kCAFillRuleEvenOdd
        path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
    }

    // Translucent sheet/dialog windows (`index > 0`) warm up their `_UIReplicantView` slot at
    // near-zero opacity (`0.004f`) without hiding the live sheet until [activateOverlayMasks] fires
    // atomically right when the new theme commits — preventing both sheet dropout and double scrim.
    private val innerLiveMasks: List<Pair<UIView, CAShapeLayer>> = liveOverlayViews.map { liveView ->
        val liveMask = CAShapeLayer().apply {
            frame = liveView.bounds
            path = buildCirclePath(localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
        }
        liveView to liveMask
    }

    private val maskedSnapshotHost = UIView(frame = bounds).apply {
        addSubview(snapshotView)
        layer.mask = outerMaskLayer
    }

    private val rimLayer: CAShapeLayer? = rimUiColor?.let { color ->
        CAShapeLayer().apply {
            frame = bounds
            fillColor = UIColor.clearColor.CGColor
            strokeColor = color.CGColor
            lineWidth = RIM_STROKE_WIDTH_PT
            opacity = 0f
            path = buildCirclePath(localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
        }
    }

    val containerView: UIView = UIView(frame = bounds).apply {
        userInteractionEnabled = false
        layer.opacity = if (liveOverlayViews.isEmpty()) 1f else WARMUP_OVERLAY_OPACITY
        addSubview(maskedSnapshotHost)
        rimLayer?.let(layer::addSublayer)
    }

    fun activateOverlayMask() {
        containerView.layer.opacity = 1f
        innerLiveMasks.forEach { (liveView, liveMask) -> liveView.layer.mask = liveMask }
        rimLayer?.opacity = RIM_PEAK_OPACITY
    }

    fun update(radiusPt: Double, rimOpacity: Float) {
        val circlePath = buildCirclePath(localCenterX, localCenterY, radiusPt).CGPath
        outerMaskLayer.path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, radiusPt).CGPath
        innerLiveMasks.forEach { (_, liveMask) -> liveMask.path = circlePath }
        rimLayer?.let { rim ->
            rim.path = circlePath
            rim.opacity = rimOpacity
        }
    }

    fun hideRim() {
        rimLayer?.opacity = 0f
    }

    fun remove() {
        innerLiveMasks.forEach { (liveView, liveMask) ->
            if (liveView.layer.mask === liveMask) {
                liveView.layer.mask = null
            }
        }
        containerView.removeFromSuperview()
    }
}

private class IosMultiWindowRevealHandle(
    private val slices: List<WindowSliceOverlay>,
    geometry: IosRevealGeometry,
) : PlatformWindowRevealHandle {
    override val originOnScreenPx: Offset = geometry.originOnScreenPx
    override val windowBoundsPxWidth: Float = geometry.windowBoundsPx.x
    override val windowBoundsPxHeight: Float = geometry.windowBoundsPx.y
    private val maxRadiusPt: Double = geometry.maxRadiusPt
    override val maxRadiusPx: Float = geometry.maxRadiusPx

    override fun activateOverlayMasks() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        slices.forEach(WindowSliceOverlay::activateOverlayMask)
        CATransaction.commit()
        CATransaction.flush()
    }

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
        CATransaction.flush()
    }

    override fun dispose() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        slices.forEach(WindowSliceOverlay::remove)
        CATransaction.commit()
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
