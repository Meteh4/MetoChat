@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.LayoutDirection
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.rememberZoomableState

/** How far media zooms in, relative to its own pixel size (Telephoto raises it for small media). */
internal const val MAX_ZOOM = 3f

/**
 * The zoom of a photo or a video (R-VIEW-3): Telephoto's pinch, double tap (cycles fit / zoomed),
 * one-finger zoom (double tap and drag), flings with rubber banding and mouse wheel on desktop,
 * all cooperating with the pager. The zoom bounds are the rectangle the page **draws** the media
 * in, for the media's own size swapped for a sideways rotation ([mediaContentLocation]), so they
 * are the rotated media's fit box whatever the viewport. Rotating resets the zoom, and the bounds
 * follow the rotated size ([ZoomablePhoto] and [VideoPage] apply the rotation to their content).
 */
@Composable
internal fun rememberMediaZoom(contentSize: Size?, quarterTurns: Int): ZoomableState {
    val zoomState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = MAX_ZOOM))
    val sideways = quarterTurns % 2 != 0
    LaunchedEffect(zoomState, contentSize, sideways) {
        zoomState.setContentLocation(mediaContentLocation(contentSize, sideways))
    }
    LaunchedEffect(zoomState, quarterTurns) {
        if (zoomState.zoomFraction?.let { it > 0f } == true) zoomState.resetZoom()
    }
    return zoomState
}

/**
 * What Telephoto is told the media occupies inside its page: the rectangle the page draws it in.
 *
 * Telephoto multiplies its content by **zero** while the location is `Unspecified` or its
 * rectangle is empty — "effectively hide the content", as `RealZoomableContentTransformation`
 * puts it — and the viewer used to hand it exactly that for any photo whose size it did not know
 * (`scaledInsideAndCenterAligned(null)` is `Unspecified`), or knew only as zero. That is the page
 * that opened black and only appeared once the photo had decoded (or never, if it failed to).
 * Unknown or unusable dimensions now give the square [ZoomablePhoto] draws until the real size
 * arrives, so the bounds and the picture agree from the first frame (ADR 0063).
 *
 * @param contentSize the media's own pixel size, or `null` while unknown.
 * @param sideways whether the media is rotated by an odd number of quarter turns.
 */
internal fun mediaContentLocation(contentSize: Size?, sideways: Boolean): ZoomableContentLocation =
    FittedMediaLocation(contentSize = contentSize, sideways = sideways)

/** The fit rectangle of [contentSize] at [sideways], centred in the page. */
private class FittedMediaLocation(
    private val contentSize: Size?,
    private val sideways: Boolean,
) : ZoomableContentLocation {

    override fun location(layoutSize: Size, direction: LayoutDirection): Rect {
        val usable = contentSize?.takeIf { it.isUsable() }
        val oriented = when {
            usable == null -> null
            sideways -> Size(usable.height, usable.width)
            else -> usable
        }
        // A null or unusable size gives the square the page draws, which is never empty: an empty
        // rectangle would hide the media just as an unspecified location does.
        val fitted = fittedPhotoSize(layoutSize, oriented)
        return Rect(
            offset = Offset(
                x = (layoutSize.width - fitted.width) / 2f,
                y = (layoutSize.height - fitted.height) / 2f,
            ),
            size = fitted,
        )
    }
}
