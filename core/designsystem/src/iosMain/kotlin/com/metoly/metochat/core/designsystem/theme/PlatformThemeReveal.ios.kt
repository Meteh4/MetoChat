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
import platform.UIKit.UIGraphicsImageRendererFormat
import platform.UIKit.UIImage
import platform.UIKit.UIImageView
import platform.UIKit.UIView
import platform.UIKit.UIWindow

private const val MIN_INITIAL_RADIUS_PT = 0.5
private const val RIM_STROKE_WIDTH_PT = 1.5
private const val RIM_PEAK_OPACITY = 0.24f

private var activeIosRevealOverlay: IosCompositeRevealHandle? = null

internal actual val usesNativeWindowReveal: Boolean = true

internal actual fun primePlatformRevealReadback(): Boolean {
    var flippedAny = false
    for (window in findActiveIosWindows()) {
        if (enableMetalLayerReadback(window.layer)) {
            flippedAny = true
        }
    }
    return flippedAny
}

/**
 * Flattens all visible app/modal `UIWindow`s into **one independent, fully opaque `CGImage` copy**
 * (`UIGraphicsImageRenderer` + `drawViewHierarchyInRect`) and places a single masked `UIImageView`
 * at the top of the frontmost `UIWindow`.
 *
 * Why a dedicated `UIImage` copy instead of `snapshotViewAfterScreenUpdates` (`_UIReplicantView`):
 * `_UIReplicantView` shares `CAMetalLayer`'s 3-buffer swapchain `IOSurface` without copying pixels;
 * as soon as Skia renders 3 frames in the new theme, it overwrites that shared `IOSurface` in place
 * and makes the curtain itself flash! A true `UIImage` owns completely independent bitmap memory
 * (`alpha = 1.0` everywhere, zero double scrim, zero `IOSurface` aliasing) so nothing rendered
 * underneath can ever bleed through or blink.
 */
internal actual fun startPlatformWindowReveal(
    tapOriginOnScreenPx: Offset?,
    density: Float,
    rimColor: Color,
): PlatformWindowRevealHandle? {
    val windows = findActiveIosWindows()
    val topWindow = windows.lastOrNull() ?: return null
    return resolveScreenRevealGeometry(topWindow, tapOriginOnScreenPx, density)?.let { geometry ->
        mountOpaqueCurtainOnTopWindow(windows = windows, topWindow = topWindow, geometry = geometry, rimColor = rimColor)
    }
}

private fun mountOpaqueCurtainOnTopWindow(
    windows: List<UIWindow>,
    topWindow: UIWindow,
    geometry: IosRevealGeometry,
    rimColor: Color,
): PlatformWindowRevealHandle? {
    val previousOverlay = activeIosRevealOverlay
    previousOverlay?.hideRimForCapture()

    val screenBounds = topWindow.screen.bounds
    val mergedSnapshot = captureFlattenedOpaqueImage(
        windows = windows,
        screenBounds = screenBounds,
        screenScale = topWindow.screen.scale,
    )
    previousOverlay?.dispose()

    return mergedSnapshot?.let { snapshot ->
        val rimUiColor = UIColor.colorWithRed(
            red = rimColor.red.toDouble(),
            green = rimColor.green.toDouble(),
            blue = rimColor.blue.toDouble(),
            alpha = 1.0,
        )
        val topOriginX = topWindow.frame.useContents { origin.x }
        val topOriginY = topWindow.frame.useContents { origin.y }
        val overlay = SingleOpaqueCurtainOverlay(
            bounds = topWindow.bounds,
            mergedImage = snapshot,
            localCenterX = geometry.originScreenPtX - topOriginX,
            localCenterY = geometry.originScreenPtY - topOriginY,
            rimUiColor = rimUiColor,
        )

        CATransaction.begin()
        CATransaction.setDisableActions(true)
        topWindow.addSubview(overlay.containerView)
        CATransaction.commit()
        CATransaction.flush()

        IosCompositeRevealHandle(overlay = overlay, geometry = geometry)
            .also { handle -> activeIosRevealOverlay = handle }
    }
}

private fun captureFlattenedOpaqueImage(
    windows: List<UIWindow>,
    screenBounds: CValue<CGRect>,
    screenScale: Double,
): UIImage? = runCatching {
    val format = UIGraphicsImageRendererFormat.preferredFormat().apply {
        opaque = true
        scale = screenScale
    }
    UIGraphicsImageRenderer(bounds = screenBounds, format = format).imageWithActions { _ ->
        // Fill alpha = 1.0 first so the resulting CGImage is 100% opaque across every pixel;
        // translucent sheet scrims composite once into this bitmap and never double-stack over live views.
        UIColor.blackColor.setFill()
        UIBezierPath.bezierPathWithRect(screenBounds).fill()
        for (window in windows) {
            window.drawViewHierarchyInRect(window.frame, afterScreenUpdates = false)
        }
    }
}.getOrNull()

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
    topWindow: UIWindow,
    tapOriginOnScreenPx: Offset?,
    density: Float,
): IosRevealGeometry? {
    val screenBounds = topWindow.screen.bounds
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

private class SingleOpaqueCurtainOverlay(
    private val bounds: CValue<CGRect>,
    mergedImage: UIImage,
    private val localCenterX: Double,
    private val localCenterY: Double,
    rimUiColor: UIColor,
) {
    private val maskLayer = CAShapeLayer().apply {
        frame = bounds
        fillRule = kCAFillRuleEvenOdd
        path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
    }

    private val snapshotImageView = UIImageView(frame = bounds).apply {
        opaque = true
        image = mergedImage
        layer.mask = maskLayer
    }

    private val rimLayer = CAShapeLayer().apply {
        frame = bounds
        fillColor = UIColor.clearColor.CGColor
        strokeColor = rimUiColor.CGColor
        lineWidth = RIM_STROKE_WIDTH_PT
        opacity = RIM_PEAK_OPACITY
        path = buildCirclePath(localCenterX, localCenterY, MIN_INITIAL_RADIUS_PT).CGPath
    }

    val containerView: UIView = UIView(frame = bounds).apply {
        userInteractionEnabled = false
        addSubview(snapshotImageView)
        layer.addSublayer(rimLayer)
    }

    fun update(radiusPt: Double, rimOpacity: Float) {
        maskLayer.path = buildEvenOddMaskPath(bounds, localCenterX, localCenterY, radiusPt).CGPath
        rimLayer.path = buildCirclePath(localCenterX, localCenterY, radiusPt).CGPath
        rimLayer.opacity = rimOpacity
    }

    fun hideRim() {
        rimLayer.opacity = 0f
    }

    fun remove() {
        containerView.removeFromSuperview()
    }
}

private class IosCompositeRevealHandle(
    private val overlay: SingleOpaqueCurtainOverlay,
    geometry: IosRevealGeometry,
) : PlatformWindowRevealHandle {
    override val originOnScreenPx: Offset = geometry.originOnScreenPx
    override val windowBoundsPxWidth: Float = geometry.windowBoundsPx.x
    override val windowBoundsPxHeight: Float = geometry.windowBoundsPx.y
    private val maxRadiusPt: Double = geometry.maxRadiusPt
    override val maxRadiusPx: Float = geometry.maxRadiusPx

    override fun updateProgress(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val radiusPt = max(MIN_INITIAL_RADIUS_PT, maxRadiusPt * clamped.toDouble())
        val rimOpacity = RIM_PEAK_OPACITY * (1f - clamped)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        overlay.update(radiusPt = radiusPt, rimOpacity = rimOpacity)
        CATransaction.commit()
    }

    fun hideRimForCapture() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        overlay.hideRim()
        CATransaction.commit()
        CATransaction.flush()
    }

    override fun dispose() {
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        overlay.remove()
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
