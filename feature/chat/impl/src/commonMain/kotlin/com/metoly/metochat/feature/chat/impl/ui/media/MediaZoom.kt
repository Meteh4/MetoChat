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
 */
@Composable
internal fun rememberMediaZoom(contentSize: Size?, quarterTurns: Int): ZoomableState {
    val zoomState = rememberZoomableState(zoomSpec = ZoomSpec(maxZoomFactor = MAX_ZOOM))
    val sideways = quarterTurns % 2 != 0
    LaunchedEffect(zoomState, contentSize, sideways) {
        val size = contentSize?.let { if (sideways) Size(it.height, it.width) else it }
        zoomState.setContentLocation(ZoomableContentLocation.scaledInsideAndCenterAligned(size))
    }
    LaunchedEffect(zoomState, quarterTurns) {
        if (zoomState.zoomFraction?.let { it > 0f } == true) zoomState.resetZoom()
    }
    return zoomState
}
