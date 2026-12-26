@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.media.video.VideoPreview
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
// Wildcards: Objective-C category members (e.g. AVAsset.tracksWithMediaType) are Kotlin extensions.
import platform.AVFoundation.*
import platform.CoreGraphics.*
import platform.CoreMedia.*
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy

/** The video facts and trim-strip frames from AVFoundation. */
@OptIn(ExperimentalForeignApi::class)
internal class IosVideoToolkit(private val ioDispatcher: CoroutineDispatcher) : VideoToolkit {

    private val log = Logger.withTag("VideoToolkit")

    override val isSupported: Boolean = true

    override suspend fun preview(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview =
        withContext(ioDispatcher) {
            try {
                read(uri, frameCount, frameMaxDimension)
            } catch (error: Exception) {
                coroutineContext.ensureActive()
                log.w(error) { "Reading a video failed" }
                VideoPreview.Empty
            }
        }

    private suspend fun read(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview {
        val url = videoUrl(uri) ?: return VideoPreview.Empty
        val asset = AVURLAsset(uRL = url, options = null)
        val seconds = CMTimeGetSeconds(asset.duration)
        val durationMillis = if (seconds.isFinite() && seconds > 0) (seconds * MILLIS_PER_SECOND).toLong() else null
        val track = asset.tracksWithMediaType(AVMediaTypeVideo ?: "vide").firstOrNull() as? AVAssetTrack
        // The displayed size: the stored size turned by the track's rotation.
        val size = track?.let { CGSizeApplyAffineTransform(it.naturalSize, it.preferredTransform) }
            ?.useContents { abs(width).roundToInt() to abs(height).roundToInt() }
        val frames = ArrayList<ByteArray>(frameCount)
        if (durationMillis != null && frameCount > 0) {
            val generator = AVAssetImageGenerator(asset = asset).apply {
                appliesPreferredTrackTransform = true
                maximumSize = CGSizeMake(frameMaxDimension.toDouble(), frameMaxDimension.toDouble())
            }
            // Each frame from the middle of its slice, so the strip spans the whole video; the
            // generator's default tolerance takes the nearest keyframe, which keeps a strip quick.
            for (index in 0 until frameCount) {
                currentCoroutineContext().ensureActive()
                val time = seconds * (2 * index + 1) / (2 * frameCount)
                frameJpeg(generator, time)?.let(frames::add)
            }
        }
        return VideoPreview(
            durationMillis = durationMillis,
            width = size?.first?.takeIf { it > 0 },
            height = size?.second?.takeIf { it > 0 },
            frames = frames,
        )
    }

    private fun frameJpeg(generator: AVAssetImageGenerator, seconds: Double): ByteArray? {
        val time = CMTimeMakeWithSeconds(seconds, TIMESCALE)
        val frame = generator.copyCGImageAtTime(time, actualTime = null, error = null) ?: return null
        return try {
            UIImageJPEGRepresentation(UIImage.imageWithCGImage(frame), FRAME_QUALITY)?.toByteArray()
        } finally {
            CGImageRelease(frame)
        }
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        val bytes = ByteArray(size)
        if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return bytes
    }

    private companion object {
        const val TIMESCALE = 600
        const val MILLIS_PER_SECOND = 1000.0
        const val FRAME_QUALITY = 0.7
    }
}

/** The `NSURL` of a picked video: a `file:` uri or a path. */
internal fun videoUrl(uri: String): NSURL? =
    if (uri.startsWith("file:")) NSURL.URLWithString(uri) else NSURL.fileURLWithPath(uri)
