@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.map

import coil3.network.NetworkHeaders
import com.metoly.metochat.core.common.http.AppHttpIdentity

/**
 * OpenStreetMap's standard tile layer: free, with conditions (tile usage policy): show
 * [ATTRIBUTION], send an identifying User-Agent, cache tiles (Coil's disk cache does) and keep
 * usage moderate (no prefetching or offline downloads).
 */
public object OsmTiles {

    public const val ATTRIBUTION: String = "© OpenStreetMap contributors"
    public const val COPYRIGHT_URL: String = "https://www.openstreetmap.org/copyright"

    public const val MIN_ZOOM: Int = 2
    public const val MAX_ZOOM: Int = 19

    /** Pixels per tile edge in the tile images. */
    public const val TILE_PIXELS: Int = 256

    public fun url(zoom: Int, x: Int, y: Int): String = "https://tile.openstreetmap.org/$zoom/$x/$y.png"

    internal val headers: NetworkHeaders = NetworkHeaders.Builder()
        .set("User-Agent", AppHttpIdentity.USER_AGENT)
        .set("Referer", AppHttpIdentity.WEBSITE)
        .build()
}
