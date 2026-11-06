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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import kotlinx.cinterop.useContents
import kotlinx.cinterop.value
import kotlinx.coroutines.isActive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemVideoOutput
import platform.AVFoundation.addOutput
import platform.AVFoundation.asset
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.naturalSize
import platform.AVFoundation.preferredTransform
import platform.AVFoundation.removeOutput
import platform.AVFoundation.tracksWithMediaType
import platform.CoreFoundation.CFRelease
import platform.CoreGraphics.CGSizeApplyAffineTransform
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/** Frame-pump diagnostics; a pump error is a warning, the rest is chatter. */
private val log = Logger.withTag("VideoFrames")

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
    // The track's shape, read once per item: the frames arrive as they are *stored*, so a phone's
    // portrait video — a landscape frame with a quarter turn on its track — would otherwise be
    // drawn sideways into the box its own size asks for (ADR 0066 §7). The track is not an
    // observable value, so the two moments it can be read are the keys: the library's metadata
    // lands with the item's size, and the first frame means the item is attached.
    val hasFrame = frame != null
    val metadataWidth = playerState.metadata.width
    val metadataHeight = playerState.metadata.height
    val shown = remember(playerState, metadataWidth, metadataHeight, hasFrame) {
        ShownVideo(
            displaySize = videoDisplaySize(playerState),
            rotationDegrees = videoRotationDegrees(playerState),
        )
    }
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .aspectRatio(liveVideoAspectRatio(playerState, shown.displaySize)),
        ) {
            val image = frame ?: return@Canvas
            drawFittedImage(image, contentScale, shown.rotationDegrees)
        }
    }
}

/** How the track wants its frames shown: the size ([displaySize]) and the [rotationDegrees]. */
private data class ShownVideo(val displaySize: Size?, val rotationDegrees: Int)

/**
 * The size the frames are shown at: the stored size turned by the track's `preferredTransform`,
 * which is also what a quarter turn swaps. `null` until the item carries a video track.
 */
internal actual fun videoDisplaySize(playerState: VideoPlayerState): Size? {
    val track = videoTrack(playerState) ?: return null
    val size = CGSizeApplyAffineTransform(track.naturalSize, track.preferredTransform)
    return size.useContents {
        val shownWidth = abs(width).roundToInt()
        val shownHeight = abs(height).roundToInt()
        if (shownWidth > 0 && shownHeight > 0) Size(shownWidth.toFloat(), shownHeight.toFloat()) else null
    }
}

/**
 * The quarter turns the track asks for — 0, 90, 180 or 270 — the rotation a player applies to the
 * stored frame before showing it. The matrix's linear part is that angle's cosine and sine in `a`
 * and `b`, so `atan2(b, a)` is the angle itself; anything that is not a quarter turn (a mirrored
 * transform, a slightly off one) snaps to the nearest, because a frame can only be turned that
 * way. A positive angle turns the frame clockwise on screen, where y points down.
 */
private fun videoRotationDegrees(playerState: VideoPlayerState): Int {
    val transform = videoTrack(playerState)?.preferredTransform ?: return 0
    val degrees = transform.useContents { atan2(b, a) * DEGREES_PER_RADIAN }
    if (!degrees.isFinite()) return 0
    val quarters = (degrees / QUARTER_TURN_DEGREES).roundToInt()
    return (quarters * QUARTER_TURN_DEGREES % FULL_TURN + FULL_TURN) % FULL_TURN
}

/** The item's video track: what the frames are decoded from, and what the transform is on. */
private fun videoTrack(playerState: VideoPlayerState): AVAssetTrack? {
    val player = (playerState as? DefaultVideoPlayerState)?.player ?: return null
    val item = player.currentItem ?: return null
    val tracks = item.asset.tracksWithMediaType(AVMediaTypeVideo ?: "vide")
    return tracks.firstOrNull() as? AVAssetTrack
}

/**
 * Draws [image] scaled and centered in this [DrawScope] the way [contentScale] maps its frames,
 * turned by [rotationDegrees] — the rotation the video's track asks for and the pixel buffer does
 * not carry (ADR 0066 §7). The turn happens about the centre, so the turned frame lands exactly on
 * the centred rectangle the fit chose.
 */
private fun DrawScope.drawFittedImage(
    image: ImageBitmap,
    contentScale: ContentScale,
    rotationDegrees: Int,
) {
    // The frame's size on screen: a quarter turn puts the stored frame on its side.
    val quarterTurn = rotationDegrees % HALF_TURN != 0
    val shownWidth = if (quarterTurn) image.height.toFloat() else image.width.toFloat()
    val shownHeight = if (quarterTurn) image.width.toFloat() else image.height.toFloat()
    if (shownWidth <= 0f || shownHeight <= 0f || size.width <= 0f || size.height <= 0f) return
    val scale = contentScale.computeScaleFactor(Size(shownWidth, shownHeight), size)
    val dstWidth = shownWidth * scale.scaleX
    val dstHeight = shownHeight * scale.scaleY
    // Before the turn the frame fills the transposed rectangle; turning it about the centre makes
    // it fill the dstWidth × dstHeight rectangle instead.
    val boxWidth = if (quarterTurn) dstHeight else dstWidth
    val boxHeight = if (quarterTurn) dstWidth else dstHeight
    val pivot = center
    withTransform({ rotate(degrees = rotationDegrees.toFloat(), pivot = pivot) }) {
        drawImage(
            image = image,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset(
                ((size.width - boxWidth) / 2f).roundToInt(),
                ((size.height - boxHeight) / 2f).roundToInt(),
            ),
            dstSize = IntSize(boxWidth.roundToInt(), boxHeight.roundToInt()),
        )
    }
}

/**
 * Pulls the player's frames into Compose: one `AVPlayerItemVideoOutput` per player, sampled at
 * most once per 1/60 s (see [MIN_FRAME_PULL_NANOS]) and copied into a double-buffered Skia bitmap
 * (one buffer is always safe for Compose to draw while the other fills). A pull happens while the video plays, before the first
 * frame, and whenever the item time moves (a seek while paused); a steady pause pulls nothing.
 * `hasNewPixelBufferForItemTime` is deliberately not consulted — it is documented to return
 * `false` forever in some setups (Apple Radar-era bug reports), and `copyPixelBufferForItemTime`
 * is the call that actually vends frames.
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
        var lastSeconds = Double.NaN
        // When the last frame was pulled, in frame time: a pull copies a whole frame, so the pump
        // keeps to the rate a 60 fps video needs even on a 120 Hz ProMotion display.
        var lastPullNanos = Long.MIN_VALUE
        var misses = 0
        try {
            while (isActive) {
                val nanos = withFrameNanos { it }
                if (lastPullNanos != Long.MIN_VALUE && nanos - lastPullNanos < MIN_FRAME_PULL_NANOS) continue
                try {
                    val item = player.currentItem
                    if (item == null) continue
                    // equals (ObjC isEqual:), never reference identity: a Kotlin wrapper per
                    // ObjC object need not be the same instance across calls, and a mismatch
                    // would re-add the output every frame and starve it of frames.
                    if (attached != item) {
                        attached?.removeOutput(output)
                        item.addOutput(output)
                        attached = item
                        log.d { "Video output attached to the item" }
                    }
                    val time = player.currentTime()
                    val seconds = CMTimeGetSeconds(time)
                    val needFrame = playerState.isPlaying || frame.value == null || seconds != lastSeconds
                    lastSeconds = seconds
                    if (!needFrame) continue
                    lastPullNanos = nanos
                    val buffer = output.copyPixelBufferForItemTime(time, null)
                    if (buffer == null) {
                        misses++
                        if (misses == 60 || misses % 600 == 0) {
                            log.d { "No video frame yet after $misses tries" }
                        }
                        continue
                    }
                    try {
                        buffers.copyFrom(buffer)?.let { image ->
                            if (frame.value == null) {
                                log.d { "First video frame ${image.width}x${image.height}" }
                            }
                            frame.value = image
                        }
                    } finally {
                        CFRelease(buffer.reinterpret())
                    }
                    misses = 0
                } catch (t: Throwable) {
                    // One bad frame must not end the pump; the next tick tries again.
                    log.w(t) { "Reading a video frame failed" }
                }
            }
        } finally {
            attached?.removeOutput(output)
            buffers.close()
        }
    }
    return frame
}

/**
 * The least time between two frame pulls: one frame per 1/60 s. Each pull copies the frame — about
 * 8 MB for 1080p — and a ProMotion display would otherwise ask for twice that work every frame,
 * half of which the screen never shows.
 */
private const val MIN_FRAME_PULL_NANOS = 1_000_000_000L / 61L

/** Rotation arithmetic: whole quarter turns, in degrees, and radians to degrees. */
private const val QUARTER_TURN_DEGREES = 90
private const val HALF_TURN = 180
private const val FULL_TURN = 360
private const val DEGREES_PER_RADIAN = 180.0 / PI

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

    /** Bitmaps replaced by a new size, freed once a frame has been drawn since (see [copyFrom]). */
    private val replaced = ArrayList<Bitmap>(2)

    private var transferSession: CPointer<ByteVar>? = null
    private var scratch: CVPixelBufferRef? = null
    private var scratchWidth = 0
    private var scratchHeight = 0

    /** Copies [buffer]'s rows — converted to BGRA first if needed — and returns the bitmap. */
    fun copyFrom(buffer: CVPixelBufferRef): ImageBitmap? {
        // A replaced bitmap may still be inside the frame Compose drew last: it is freed here, a
        // frame later, rather than the moment the new size is allocated.
        if (replaced.isNotEmpty()) {
            replaced.forEach { it.close() }
            replaced.clear()
        }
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
                    bitmaps[i]?.let { replaced += it }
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
        // The bitmaps in use are left to the collector: the frame Compose drew last may still be
        // reading the one the state points at.
        if (replaced.isNotEmpty()) {
            replaced.forEach { it.close() }
            replaced.clear()
        }
        scratch?.let { CFRelease(it.reinterpret()) }
        scratch = null
        transferSession?.let {
            VTPixelTransferSessionInvalidate(it.reinterpret())
            CFRelease(it.reinterpret())
        }
        transferSession = null
    }
}
