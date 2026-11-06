@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.geometry.Size
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableContentLocation
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.rememberZoomableState

/** How far media zooms in, relative to its own pixel size (Telephoto raises it for small media). */
internal const val MAX_ZOOM = 3f

/**
 * The zoom of a photo or a video (R-VIEW-3): Telephoto's pinch, double tap (cycles fit / zoomed),
 * one-finger zoom (double tap and drag), flings with rubber banding and mouse wheel on desktop,
 * all cooperating with the pager. The zoom bounds follow [contentSize] — the media's own size,
 * swapped for a sideways rotation — through `scaledInsideAndCenterAligned`, so they are the
 * rotated media's fit box whatever the viewport. Rotating resets the zoom, and the bounds follow
 * the rotated size ([ZoomablePhoto] and [VideoPage] apply the rotation to their content).
 * Photo and video content already paints a Fit-scaled frame, so [contentAlreadyFitted] reports
 * those actual bounds and prevents Telephoto from scaling a small frame a second time.
 */
@Composable
internal fun rememberMediaZoom(
    contentSize: Size?,
    quarterTurns: Int,
    contentAlreadyFitted: Boolean = false,
): ZoomableState {
    val zoomState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = MAX_ZOOM))
    val sideways = quarterTurns % 2 != 0
    LaunchedEffect(zoomState, contentSize, sideways, contentAlreadyFitted) {
        val size = contentSize?.let { if (sideways) Size(it.height, it.width) else it }
        zoomState.setContentLocation(mediaContentLocation(size, contentAlreadyFitted))
    }
    LaunchedEffect(zoomState, quarterTurns) {
        if (zoomState.zoomFraction?.let { it > 0f } == true) zoomState.resetZoom()
    }
    return zoomState
}

/**
 * The photo and video both draw using Fit, even when the source is smaller than the viewport.
 * Inside would report smaller, unscaled bounds to Telephoto, whose own Fit would then enlarge the
 * already-fitted content a second time. Unknown photo dimensions use the same centered square
 * that [fittedPhotoSize] lays out, instead of an unspecified location that hides the content.
 *
 * The deprecated Telephoto helper is intentional: its documented contract describes content
 * already drawn with Fit; `scaledInsideAndCenterAligned` explicitly does not enlarge small media.
 */
@Suppress("DEPRECATION")
internal fun mediaContentLocation(size: Size?, contentAlreadyFitted: Boolean): ZoomableContentLocation =
    if (contentAlreadyFitted) {
        ZoomableContentLocation.scaledToFitAndCenterAligned(size ?: Size(1f, 1f))
    } else {
        ZoomableContentLocation.scaledInsideAndCenterAligned(size)
    }
