@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import io.github.kdroidfilter.composemediaplayer.DefaultVideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.reinterpret
import kotlinx.coroutines.isActive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemVideoOutput
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.removeOutput
import platform.CoreFoundation.CFRelease
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVPixelBufferPixelFormatTypeKey
import platform.CoreVideo.kCVPixelFormatType_32BGRA
import platform.posix.memcpy
import kotlin.math.roundToInt

/**
 * The iOS video canvas (ADR 0031).
 *
 * The library's `VideoPlayerSurface` sizes its canvas from `VideoPlayerState.aspectRatio`, and
 * its iOS state computes that **once** — a `val` initialized from the 16:9 default — and never
 * again when the video's size lands: every video that is not 16:9 blows past its rectangle. This
 * canvas sizes itself from [liveVideoAspectRatio] instead — the shared measure the chat screen
 * already trusts — and keeps the source's aspect while `zoomable` reports 0 video size.
 *
 * It also **draws the video into the composition** (`AVPlayerItemVideoOutput` → Skia bitmap →
 * [Canvas]) instead of hosting an `AVPlayerLayer` in a `UIKitView`. Haze captures the pixels
 * Compose draws; a UIKit interop view is composited outside that layer and Compose punches a
 * transparent cut-out where it sits, so an `AVPlayerLayer` can never be a glass source and the
 * glass loses its subject the moment playback starts (ADR 0031, "Glass over a platform player").
 * Frame pixels drawn by Compose are captured like any other content, so the glass over the video
 * blurs the live picture. The library's `UIProgressIndicator` is dropped (unused: the caller draws
 * the seek bar), and `player.controls` is never shown, exactly as before.
 */
@Composable
internal actual fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier,
    contentScale: ContentScale,
) {
    val frame by rememberVideoFrame(playerState)
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .aspectRatio(liveVideoAspectRatio(playerState)),
        ) {
            val image = frame ?: return@Canvas
            drawFittedImage(image, contentScale)
        }
    }
}

/** Draws [image] scaled and centered in this [DrawScope] the way [contentScale] maps its frames. */
private fun DrawScope.drawFittedImage(image: ImageBitmap, contentScale: ContentScale) {
    val srcW = image.width.toFloat()
    val srcH = image.height.toFloat()
    if (srcW <= 0f || srcH <= 0f || size.width <= 0f || size.height <= 0f) return
    val scale = contentScale.computeScaleFactor(Size(srcW, srcH), size)
    val dstW = srcW * scale.scaleX
    val dstH = srcH * scale.scaleY
    drawImage(
        image = image,
        srcSize = IntSize(image.width, image.height),
        dstOffset = IntOffset(
            ((size.width - dstW) / 2f).roundToInt(),
            ((size.height - dstH) / 2f).roundToInt(),
        ),
        dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt()),
    )
}

/**
 * Pulls the player's frames into Compose: one `AVPlayerItemVideoOutput` per player, sampled once
 * per display tick and copied into a double-buffered Skia bitmap (one buffer is always safe for
 * Compose to draw while the other fills). While paused, the output reports no new frame, so the
 * last picture simply stays. Seeks while paused still update: the seek produces a new frame.
 */
@Composable
private fun rememberVideoFrame(playerState: VideoPlayerState): State<ImageBitmap?> {
    val frame = remember { mutableStateOf<ImageBitmap?>(null) }
    val player = (playerState as? DefaultVideoPlayerState)?.player
    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        val output = AVPlayerItemVideoOutput(pixelBufferAttributes = pixelBufferAttributes())
        val buffers = FrameBitmaps()
        var attached: AVPlayerItem? = null
        try {
            while (isActive) {
                withFrameNanos { }
                val item = player.currentItem
                if (item !== attached) {
                    attached?.removeOutput(output)
                    item?.addOutput(output)
                    attached = item
                }
                if (attached == null) continue
                val time = player.currentTime()
                if (!output.hasNewPixelBufferForItemTime(time)) continue
                val buffer = output.copyPixelBufferForItemTime(time, null) ?: continue
                try {
                    buffers.copyFrom(buffer)?.let { image -> frame.value = image }
                } finally {
                    CFRelease(buffer.reinterpret())
                }
            }
        } finally {
            attached?.removeOutput(output)
        }
    }
    return frame
}

/** Frames arrive as BGRA pixels — the same layout the desktop surfaces copy into Skia bitmaps. */
private fun pixelBufferAttributes(): Map<Any?, *> = mapOf(
    kCVPixelBufferPixelFormatTypeKey to kCVPixelFormatType_32BGRA.toInt(),
)

/** Two Skia bitmaps the pump alternates between: one is always safe for Compose to draw. */
private class FrameBitmaps {
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private val images = arrayOfNulls<ImageBitmap>(2)
    private var next = 0
    private var width = 0
    private var height = 0

    /** Copies [buffer]'s BGRA rows into the free bitmap and returns its Compose wrapper. */
    fun copyFrom(buffer: CVPixelBufferRef): ImageBitmap? {
        if (CVPixelBufferLockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly) != 0) return null
        try {
            val width = CVPixelBufferGetWidth(buffer).toInt()
            val height = CVPixelBufferGetHeight(buffer).toInt()
            if (width <= 0 || height <= 0) return null
            val srcAddr = CVPixelBufferGetBaseAddress(buffer)?.rawValue ?: return null
            val srcStride = CVPixelBufferGetBytesPerRow(buffer).toInt()
            if (width != this.width || height != this.height) {
                this.width = width
                this.height = height
                repeat(2) { i ->
                    val bitmap = Bitmap().apply {
                        allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE))
                    }
                    bitmaps[i] = bitmap
                    images[i] = bitmap.asComposeImageBitmap()
                }
                next = 0
            }
            val index = next
            next = 1 - next
            val bitmap = bitmaps[index] ?: return null
            val pixmap = bitmap.peekPixels() ?: return null
            val dstAddr = pixmap.addr
            val dstStride = pixmap.rowBytes.toInt()
            val rowBytes = width * 4
            for (y in 0 until height) {
                memcpy(
                    interpretCPointer<ByteVar>(dstAddr + y.toLong() * dstStride),
                    interpretCPointer<ByteVar>(srcAddr + y.toLong() * srcStride),
                    rowBytes.toULong(),
                )
            }
            return images[index]
        } finally {
            CVPixelBufferUnlockBaseAddress(buffer, kCVPixelBufferLock_ReadOnly)
        }
    }
}
