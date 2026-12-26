@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.metoly.metochat.core.domain.media.video.VideoCompressionPolicy
import com.metoly.metochat.core.model.media.VideoEdits
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

/**
 * Videos through Media3's Transformer: trimmed by a clipping configuration, muted by leaving the
 * audio track out, and — when re-encoding — scaled to the level's short side ([Presentation])
 * at its bit rate, H.264 and AAC, HDR tone-mapped to SDR. A video that needs none of the
 * picture changes and is already H.264 is transmuxed, not re-encoded. The Transformer lives on
 * the main looper: it is built, started, polled and canceled there.
 */
@OptIn(UnstableApi::class)
internal class AndroidVideoTranscoder(private val context: Context) : VideoTranscoder {

    override val isSupported: Boolean = true

    override suspend fun transcode(
        uri: String,
        edits: VideoEdits,
        reencode: Boolean,
        outputPath: String,
        onProgress: (Float) -> Unit,
    ) {
        val composition = composition(uri, edits, reencode)
        withContext(Dispatchers.Main.immediate) {
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(encoderFactory(edits))
                .build()
            coroutineScope {
                val progress = launch { reportProgress(transformer, onProgress) }
                try {
                    transformer.export(composition, outputPath)
                } finally {
                    progress.cancel()
                }
            }
        }
        onProgress(1f)
    }

    private fun composition(uri: String, edits: VideoEdits, reencode: Boolean): Composition {
        val item = MediaItem.Builder()
            .setUri(if (uri.startsWith("/")) Uri.fromFile(File(uri)) else uri.toUri())
            .apply { if (edits.isTrimmed) setClippingConfiguration(clipping(edits)) }
            .build()
        val effects = if (reencode) {
            val shortSide = VideoCompressionPolicy.shortSide(edits.quality)
            Effects(emptyList(), listOf(Presentation.createForShortSide(shortSide)))
        } else {
            Effects.EMPTY
        }
        val edited = EditedMediaItem.Builder(item).setRemoveAudio(edits.muted).setEffects(effects).build()
        // Media3 1.11 keeps `EditedMediaItemSequence.fromSingleItem` package-private (b/445884217);
        // `Builder(edited)` uses `TRACK_TYPE_NONE` so silent videos transmux without synthetic audio.
        @Suppress("DEPRECATION")
        val sequence = EditedMediaItemSequence.Builder(edited).build()
        return Composition.Builder(sequence)
            .apply {
                // Tone-mapping needs API 29; below it HDR video is kept as it is and may be refused.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                }
            }
            .build()
    }

    private fun clipping(edits: VideoEdits): MediaItem.ClippingConfiguration =
        MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(edits.trimStartMillis)
            .apply { edits.trimEndMillis?.let { setEndPositionMs(it) } }
            .build()

    private fun encoderFactory(edits: VideoEdits): DefaultEncoderFactory = DefaultEncoderFactory.Builder(context)
        .setRequestedVideoEncoderSettings(
            VideoEncoderSettings.Builder().setBitrate(VideoCompressionPolicy.bitrate(edits.quality)).build(),
        )
        .build()

    /** Runs the export to its end; a canceled caller cancels it (on the looper, as it must be). */
    private suspend fun Transformer.export(composition: Composition, outputPath: String) =
        suspendCancellableCoroutine { continuation ->
            addListener(
                object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (continuation.isActive) continuation.resume(Unit)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException,
                    ) {
                        if (continuation.isActive) continuation.resumeWithException(exportException)
                    }
                },
            )
            start(composition, outputPath)
            continuation.invokeOnCancellation { Handler(Looper.getMainLooper()).post { cancel() } }
        }

    private suspend fun reportProgress(transformer: Transformer, onProgress: (Float) -> Unit) {
        val holder = ProgressHolder()
        while (currentCoroutineContext().isActive) {
            if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                onProgress(holder.progress / PERCENT)
            }
            delay(PROGRESS_INTERVAL_MS.milliseconds)
        }
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
        const val PERCENT = 100f
    }
}
