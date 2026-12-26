@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import co.touchlab.kermit.Logger
import io.github.kdroidfilter.composemediaplayer.DefaultVideoPlayerState
import io.github.kdroidfilter.composemediaplayer.VideoPlayerState
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
// Category members (e.g. tracksWithMediaType) are Kotlin extensions.
import platform.AVFoundation.*
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreVideo.CVPixelBufferCreate
import platform.CoreVideo.CVPixelBufferGetBaseAddress
import platform.CoreVideo.CVPixelBufferGetBytesPerRow
import platform.CoreVideo.CVPixelBufferGetHeight
import platform.CoreVideo.CVPixelBufferGetPixelFormatType
import platform.CoreVideo.CVPixelBufferGetWidth
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferRef
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVPixelBufferPixelFormatTypeKey
import platform.CoreVideo.kCVPixelFormatType_32BGRA
import platform.VideoToolbox.VTPixelTransferSessionCreate
import platform.VideoToolbox.VTPixelTransferSessionInvalidate
import platform.VideoToolbox.VTPixelTransferSessionTransferImage
import platform.posix.memcpy
import kotlin.coroutines.resume

/** Frame-pump diagnostics; a pump error is a warning, the rest is chatter. */
private val log = Logger.withTag("VideoFrames")

/**
 * Pull video frames into Compose so the viewer's glass can capture the live image. Frame pixels
 * are in the output's coordinate space, not necessarily the track's presentation orientation.
 */
@Composable
internal actual fun VideoCanvas(
    playerState: VideoPlayerState,
    modifier: Modifier,
    contentScale: ContentScale,
    onFrameState: (Boolean, Size?) -> Unit,
) {
    val frame by rememberVideoFrame(playerState)
    val callback = rememberUpdatedState(onFrameState)
    val displayedSize = frame?.let { it.transform.displaySize(Size(it.image.width.toFloat(), it.image.height.toFloat())) }
    LaunchedEffect(frame != null, displayedSize) { callback.value(frame != null, displayedSize) }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            frame?.let { drawFittedImage(it, contentScale) }
        }
    }
}

private data class VideoFrame(val image: ImageBitmap, val transform: VideoFrameTransform)

private fun DrawScope.drawFittedImage(frame: VideoFrame, contentScale: ContentScale) {
    val image = frame.image
    val source = Size(image.width.toFloat(), image.height.toFloat())
    if (source.width <= 0f || source.height <= 0f || size.width <= 0f || size.height <= 0f) return
    val matrix = frame.transform.fittedMatrix(source, size, contentScale)
    withTransform({ transform(matrix) }) { drawImage(image) }
}

/** Load metadata away from the display loop. A composition already owns its own transforms. */
private suspend fun videoTransform(item: AVPlayerItem): VideoFrameTransform {
    if (item.videoComposition != null) return VideoFrameTransform.Identity
    val asset = item.asset
    awaitVideoKey { complete -> asset.loadValuesAsynchronouslyForKeys(listOf("tracks"), complete) }
    if (asset.statusOfValueForKey("tracks", error = null) != AVKeyValueStatusLoaded) return VideoFrameTransform.Identity
    val track = asset.tracksWithMediaType(AVMediaTypeVideo ?: "vide").firstOrNull() as? AVAssetTrack
        ?: return VideoFrameTransform.Identity
    awaitVideoKey { complete -> track.loadValuesAsynchronouslyForKeys(listOf("preferredTransform"), complete) }
    if (track.statusOfValueForKey("preferredTransform", error = null) != AVKeyValueStatusLoaded) {
        return VideoFrameTransform.Identity
    }
    return track.preferredTransform.useContents {
        VideoFrameTransform.validOrIdentity(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat())
    }
}

/** AVFoundation's asynchronous key loading avoids synchronous asset I/O on the render thread. */
private suspend fun awaitVideoKey(load: (() -> Unit) -> Unit) {
    suspendCancellableCoroutine<Unit> { continuation ->
        load { if (continuation.isActive) continuation.resume(Unit) }
    }
}

/**
 * One frame pump per player. Paused seeks retry until a frame actually arrives; an item change
 * drops the old image and its orientation before attaching to the next item.
 */
@Composable
private fun rememberVideoFrame(playerState: VideoPlayerState): State<VideoFrame?> {
    val frame = remember(playerState) { mutableStateOf<VideoFrame?>(null) }
    val player = (playerState as? DefaultVideoPlayerState)?.player
    LaunchedEffect(player) {
        if (player == null) return@LaunchedEffect
        val output = AVPlayerItemVideoOutput(pixelBufferAttributes = pixelBufferAttributes())
        val buffers = FrameBitmaps()
        var attached: AVPlayerItem? = null
        var orientation: VideoFrameTransform? = null
        var orientationJob: kotlinx.coroutines.Job? = null
        var lastSeconds = Double.NaN
        var misses = 0
        try {
            while (isActive) {
                awaitVideoFrameOpportunity(
                    isPlaying = { playerState.isPlaying },
                    awaitDisplayFrame = { withFrameNanos { } },
                )
                try {
                    val item = player.currentItem
                    if (attached != item) {
                        orientationJob?.cancel()
                        attached?.removeOutput(output)
                        attached = item
                        frame.value = null
                        orientation = null
                        lastSeconds = Double.NaN
                        if (item != null) {
                            item.addOutput(output)
                            orientationJob = launch {
                                // A failed or unavailable track must not prevent playback forever.
                                val loaded = try {
                                    withTimeoutOrNull(5_000) { videoTransform(item) }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    log.w(error) { "Reading video orientation failed" }
                                    null
                                }
                                orientation = loaded ?: VideoFrameTransform.Identity
                            }
                            log.d { "Video output attached to the item" }
                        }
                    }
                    if (item == null) continue
                    val transform = orientation ?: continue
                    val time = player.currentTime()
                    val seconds = CMTimeGetSeconds(time)
                    val needFrame = playerState.isPlaying || frame.value == null || seconds != lastSeconds
                    if (!needFrame) continue
                    // Display refresh may exceed the decoded video frame rate. Once a frame is
                    // visible, avoid copying the same decoded buffer again while playing. Paused
                    // seeks still try copy directly so a delayed seek frame can arrive.
                    if (playerState.isPlaying && frame.value != null && !output.hasNewPixelBufferForItemTime(time)) continue
                    val buffer = output.copyPixelBufferForItemTime(time, null)
                    if (buffer == null) {
                        misses++
                        if (misses == 60 || misses % 600 == 0) log.d { "No video frame yet after $misses tries" }
                        continue
                    }
                    try {
                        buffers.copyFrom(buffer)?.let { image ->
                            if (frame.value == null) log.d { "First video frame ${image.width}x${image.height}" }
                            frame.value = VideoFrame(image, transform)
                            lastSeconds = seconds
                        }
                    } finally {
                        CFRelease(buffer.reinterpret())
                    }
                    misses = 0
                } catch (t: Throwable) {
                    log.w(t) { "Reading a video frame failed" }
                }
            }
        } finally {
            orientationJob?.cancel()
            attached?.removeOutput(output)
            buffers.close()
        }
    }
    return frame
}

/** Frames arrive as BGRA pixels — the same layout the desktop surfaces copy into Skia bitmaps. */
private fun pixelBufferAttributes(): Map<Any?, *> = mapOf(
    kCVPixelBufferPixelFormatTypeKey to kCVPixelFormatType_32BGRA.toInt(),
)

/**
 * Two Skia bitmaps the pump alternates between: one is always safe for Compose to draw. Frames
 * whose pixels are not BGRA — the pipeline keeps vending the decoder's native 420v YUV; the
 * BGRA request does not survive the Map -> NSDictionary bridge — are converted first, in
 * hardware, into a scratch buffer through VTPixelTransferSession (plain C API, no bridging).
 */
private class FrameBitmaps {
    private val bitmaps = arrayOfNulls<Bitmap>(2)
    private val images = arrayOfNulls<ImageBitmap>(2)
    private var next = 0
    private var width = 0
    private var height = 0

    private var transferSession: CPointer<ByteVar>? = null
    private var scratch: CVPixelBufferRef? = null
    private var scratchWidth = 0
    private var scratchHeight = 0

    /** Copies [buffer]'s rows — converted to BGRA first if needed — and returns the bitmap. */
    fun copyFrom(buffer: CVPixelBufferRef): ImageBitmap? {
        val width = CVPixelBufferGetWidth(buffer).toInt()
        val height = CVPixelBufferGetHeight(buffer).toInt()
        if (width <= 0 || height <= 0) return null
        val source = if (CVPixelBufferGetPixelFormatType(buffer) == kCVPixelFormatType_32BGRA) {
            buffer
        } else {
            convertToBgra(buffer, width, height) ?: return null
        }
        if (CVPixelBufferLockBaseAddress(source, kCVPixelBufferLock_ReadOnly) != 0) {
            log.w { "Locking a video frame buffer failed" }
            return null
        }
        try {
            val srcAddr = CVPixelBufferGetBaseAddress(source)?.rawValue ?: return null
            val srcStride = CVPixelBufferGetBytesPerRow(source).toInt()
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
            val dstStride = pixmap.rowBytes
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
            CVPixelBufferUnlockBaseAddress(source, kCVPixelBufferLock_ReadOnly)
        }
    }

    /** Converts [buffer] to BGRA in [scratch] (hardware), or returns null. */
    private fun convertToBgra(buffer: CVPixelBufferRef, width: Int, height: Int): CVPixelBufferRef? {
        if (transferSession == null) {
            memScoped {
                val slot = alloc<CPointerVar<ByteVar>>()
                if (VTPixelTransferSessionCreate(null, slot.ptr.reinterpret()) != 0) {
                    log.w { "Creating the pixel transfer session failed" }
                    return null
                }
                transferSession = slot.value
            }
            log.d { "Converting video frames through VTPixelTransfer" }
        }
        val session = transferSession ?: return null
        if (scratch == null || scratchWidth != width || scratchHeight != height) {
            scratch?.let { CFRelease(it.reinterpret()) }
            scratch = null
            memScoped {
                val slot = alloc<CPointerVar<ByteVar>>()
                val created = CVPixelBufferCreate(
                    null,
                    width.toULong(),
                    height.toULong(),
                    kCVPixelFormatType_32BGRA,
                    null,
                    slot.ptr.reinterpret(),
                )
                if (created != 0) {
                    log.w { "Creating the scratch pixel buffer failed ($created)" }
                    return null
                }
                scratch = slot.value?.reinterpret()
            }
            scratchWidth = width
            scratchHeight = height
        }
        val destination = scratch ?: return null
        if (VTPixelTransferSessionTransferImage(session.reinterpret(), buffer, destination) != 0) {
            log.w { "Converting a video frame to BGRA failed" }
            return null
        }
        return destination
    }

    fun close() {
        scratch?.let { CFRelease(it.reinterpret()) }
        scratch = null
        transferSession?.let {
            VTPixelTransferSessionInvalidate(it.reinterpret())
            CFRelease(it.reinterpret())
        }
        transferSession = null
    }
}
