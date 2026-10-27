@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.model.media.VideoEdits
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
// Wildcards: Objective-C category members (e.g. AVAsset.tracksWithMediaType) are Kotlin extensions.
import platform.AVFoundation.*
import platform.CoreGraphics.*
import platform.CoreMedia.*
import platform.Foundation.NSURL

/**
 * Videos through an [AVAssetExportSession] over an [AVMutableComposition] that holds the kept
 * range of the video track and, unless muted, of the audio track. Without re-encoding the
 * streams pass through (an edit list makes a mid-keyframe start play from the exact frame);
 * with it a video composition scales the picture to the level's short side and the
 * highest-quality preset writes H.264 and AAC — the preset chooses the bit rate for the size,
 * which is why the editor's estimate is an estimate. The output is MP4.
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosVideoTranscoder(private val ioDispatcher: CoroutineDispatcher) : VideoTranscoder {

    override val isSupported: Boolean = true

    override suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ) = withContext(ioDispatcher) {
        val url = videoUrl(uri) ?: throw IllegalArgumentException("Not a video uri: $uri")
        val asset = AVURLAsset(uRL = url, options = null)
        val videoTrack = asset.tracksWithMediaType(AVMediaTypeVideo ?: "vide").firstOrNull() as? AVAssetTrack
            ?: throw IllegalStateException("The video has no video track")
        val audioTrack = asset.tracksWithMediaType(AVMediaTypeAudio ?: "soun").firstOrNull() as? AVAssetTrack
        val range = keptRange(asset, edits)
        val composition = AVMutableComposition()
        val video = composition.addMutableTrackWithMediaType(AVMediaTypeVideo ?: "vide", kCMPersistentTrackID_Invalid)
            ?: throw IllegalStateException("No composition video track")
        val zeroTime = CMTimeMake(value = 0, timescale = 1).asCValue()
        video.insertTimeRange(range, ofTrack = videoTrack, atTime = zeroTime, error = null)
        if (!edits.muted && audioTrack != null) {
            composition.addMutableTrackWithMediaType(AVMediaTypeAudio ?: "soun", kCMPersistentTrackID_Invalid)
                ?.insertTimeRange(range, ofTrack = audioTrack, atTime = zeroTime, error = null)
        }
        val session = if (reencode) {
            // The video composition turns the frames; the track must not turn them again.
            AVAssetExportSession(asset = composition, presetName = AVAssetExportPresetHighestQuality).apply {
                val shortSide = VideoCompressionPolicy.shortSide(edits.quality)
                setVideoComposition(
                    scaledComposition(video, videoTrack, composition.duration.asCValue(), shortSide),
                )
            }
        } else {
            video.setPreferredTransform(videoTrack.preferredTransform)
            AVAssetExportSession(asset = composition, presetName = AVAssetExportPresetPassthrough)
        }
        session.setOutputURL(NSURL.fileURLWithPath(outputPath))
        session.setOutputFileType(AVFileTypeMPEG4)
        session.setShouldOptimizeForNetworkUse(true)
        coroutineScope {
            val progress = launch { reportProgress(session, onProgress) }
            try {
                session.export()
            } finally {
                progress.cancel()
            }
        }
        onProgress(1f)
    }

    private fun keptRange(asset: AVURLAsset, edits: VideoEdits) = CMTimeRangeFromTimeToTime(
        CMTimeMakeWithSeconds(edits.trimStartMillis / MILLIS_PER_SECOND, TIMESCALE).asCValue(),
        edits.trimEndMillis
            ?.let { CMTimeMakeWithSeconds(it / MILLIS_PER_SECOND, TIMESCALE).asCValue() }
            ?: asset.duration.asCValue(),
    )

    /**
     * A composition that draws [track] turned as [source] is displayed and scaled so that the
     * shorter side is at most [shortSide] px (never scaled up), on a canvas of that size with
     * even dimensions, at most 30 frames a second.
     */
    private fun scaledComposition(
        track: AVMutableCompositionTrack,
        source: AVAssetTrack,
        duration: CValue<CMTime>,
        shortSide: Int,
    ): AVMutableVideoComposition {
        val transform = source.preferredTransform
        val (displayWidth, displayHeight) = CGSizeApplyAffineTransform(source.naturalSize, transform)
            .useContents { abs(width) to abs(height) }
        val scale = min(1.0, shortSide / min(displayWidth, displayHeight).coerceAtLeast(1.0))
        val zeroTime = CMTimeMake(value = 0, timescale = 1).asCValue()
        val layer = AVMutableVideoCompositionLayerInstruction.videoCompositionLayerInstructionWithAssetTrack(track).apply {
            val scaled = CGAffineTransformConcat(transform, CGAffineTransformMakeScale(scale, scale))
            setTransform(scaled, atTime = zeroTime)
        }
        val instruction = AVMutableVideoCompositionInstruction.videoCompositionInstruction().apply {
            setTimeRange(CMTimeRangeMake(zeroTime, duration))
            setLayerInstructions(listOf(layer))
        }
        val frameRate = source.nominalFrameRate.roundToInt().coerceIn(1, MAX_FRAME_RATE)
        return AVMutableVideoComposition.videoComposition().apply {
            setRenderSize(CGSizeMake(even(displayWidth * scale), even(displayHeight * scale)))
            setFrameDuration(CMTimeMake(value = 1, timescale = frameRate).asCValue())
            setInstructions(listOf(instruction))
        }
    }

    /** Runs the export to its end; a canceled caller cancels it. */
    private suspend fun AVAssetExportSession.export() = suspendCancellableCoroutine { continuation ->
        exportAsynchronouslyWithCompletionHandler {
            if (!continuation.isActive) return@exportAsynchronouslyWithCompletionHandler
            when (status) {
                AVAssetExportSessionStatusCompleted -> continuation.resume(Unit)
                AVAssetExportSessionStatusCancelled ->
                    continuation.resumeWithException(CancellationException("Export canceled"))
                else -> continuation.resumeWithException(
                    IllegalStateException(error?.localizedDescription ?: "Exporting the video failed"),
                )
            }
        }
        continuation.invokeOnCancellation { cancelExport() }
    }

    private suspend fun reportProgress(session: AVAssetExportSession, onProgress: (Float) -> Unit) {
        while (currentCoroutineContext().isActive) {
            onProgress(session.progress.coerceIn(0f, 1f))
            delay(PROGRESS_INTERVAL_MS.milliseconds)
        }
    }

    /** Converts Kotlin/Native's CMTime lvalue to the by-value form expected by Objective-C APIs. */
    private fun CMTime.asCValue(): CValue<CMTime> = readValue()

    /** Encoders want even dimensions. */
    private fun even(value: Double): Double = ((value / 2).roundToInt() * 2).coerceAtLeast(2).toDouble()

    private companion object {
        const val TIMESCALE = 600
        const val MILLIS_PER_SECOND = 1000.0
        const val MAX_FRAME_RATE = 30
        const val PROGRESS_INTERVAL_MS = 250L
    }
}
