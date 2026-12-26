@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
// Wildcards: Objective-C category members (e.g. AVAsset.tracksWithMediaType) are Kotlin extensions.
import platform.AVFoundation.*
import platform.CoreGraphics.*
import platform.CoreMedia.*
import platform.Foundation.NSData
import platform.Foundation.NSURL
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.posix.memcpy

/** Video details from AVFoundation. */
@OptIn(ExperimentalForeignApi::class)
internal class IosVideoInspector : VideoInspector {

    private val log = Logger.withTag("VideoInspector")

    override suspend fun inspect(uri: String): VideoDetails = try {
        val url = if (uri.startsWith("file:")) NSURL.URLWithString(uri) else NSURL.fileURLWithPath(uri)
        if (url == null) {
            VideoDetails()
        } else {
            val asset = AVURLAsset(uRL = url, options = null)
            val seconds = CMTimeGetSeconds(asset.duration)
            val track = asset.tracksWithMediaType(AVMediaTypeVideo ?: "vide").firstOrNull() as? AVAssetTrack
            // The displayed size: the stored size turned by the track's rotation.
            val size = track?.let { CGSizeApplyAffineTransform(it.naturalSize, it.preferredTransform) }
                ?.useContents { abs(width).roundToInt() to abs(height).roundToInt() }
            VideoDetails(
                width = size?.first?.takeIf { it > 0 },
                height = size?.second?.takeIf { it > 0 },
                durationMillis = if (seconds.isFinite() && seconds > 0) (seconds * MILLIS_PER_SECOND).toLong() else null,
                thumbnailJpeg = thumbnail(asset),
            )
        }
    } catch (error: Exception) {
        log.w(error) { "Reading a video failed" }
        VideoDetails()
    }

    private fun thumbnail(asset: AVURLAsset): ByteArray? {
        val generator = AVAssetImageGenerator(asset = asset).apply {
            appliesPreferredTrackTransform = true
            maximumSize = CGSizeMake(VideoDetails.THUMBNAIL_MAX_DIMENSION.toDouble(), VideoDetails.THUMBNAIL_MAX_DIMENSION.toDouble())
        }
        val frame = generator.copyCGImageAtTime(CMTimeMakeWithSeconds(FRAME_TIME_SECONDS, TIMESCALE), actualTime = null, error = null)
            ?: return null
        return try {
            UIImageJPEGRepresentation(UIImage.imageWithCGImage(frame), VideoDetails.THUMBNAIL_QUALITY / 100.0)?.toByteArray()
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
        /** Half a second in: the first frame is often black. */
        const val FRAME_TIME_SECONDS = 0.5
        const val TIMESCALE = 600
        const val MILLIS_PER_SECOND = 1000.0
    }
}
