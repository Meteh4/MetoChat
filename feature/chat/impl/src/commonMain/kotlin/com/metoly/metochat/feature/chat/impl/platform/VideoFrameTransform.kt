@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.layout.ContentScale
import kotlin.math.abs

/**
 * The linear part of an AVFoundation preferredTransform: x' = ax + cy, y' = bx + dy.
 * Translation is deliberately normalized away by the transformed bounding box: the result is
 * centered on screen regardless of the track's origin. Reflections and non-quarter-turns are kept.
 */
internal data class VideoFrameTransform(val a: Float, val b: Float, val c: Float, val d: Float) {
    fun displaySize(source: Size): Size = Size(
        abs(a) * source.width + abs(c) * source.height,
        abs(b) * source.width + abs(d) * source.height,
    )

    fun fittedMatrix(source: Size, viewport: Size, contentScale: ContentScale): Matrix {
        val display = displaySize(source)
        val scale = contentScale.computeScaleFactor(display, viewport)
        val left = (viewport.width - display.width * scale.scaleX) / 2f
        val top = (viewport.height - display.height * scale.scaleY) / 2f
        val minX = minOf(0f, a * source.width) + minOf(0f, c * source.height)
        val minY = minOf(0f, b * source.width) + minOf(0f, d * source.height)
        return Matrix().apply {
            this[0, 0] = a * scale.scaleX
            this[0, 1] = b * scale.scaleY
            this[1, 0] = c * scale.scaleX
            this[1, 1] = d * scale.scaleY
            this[3, 0] = left - minX * scale.scaleX
            this[3, 1] = top - minY * scale.scaleY
        }
    }

    companion object {
        val Identity = VideoFrameTransform(1f, 0f, 0f, 1f)

        fun validOrIdentity(a: Float, b: Float, c: Float, d: Float): VideoFrameTransform =
            if (listOf(a, b, c, d).all { it.isFinite() } && abs(a * d - b * c) > 0.000001f) {
                VideoFrameTransform(a, b, c, d)
            } else {
                Identity
            }
    }
}
