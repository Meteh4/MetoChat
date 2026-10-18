@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import android.content.Context
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.media.video.VideoPreview
import com.metoly.metochat.core.domain.media.video.VideoToolkit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** The video facts and trim-strip frames from [android.media.MediaMetadataRetriever]. */
internal class AndroidVideoToolkit(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) : VideoToolkit {

    private val log = Logger.withTag("VideoToolkit")

    override val isSupported: Boolean = true

    override suspend fun preview(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview =
        withContext(ioDispatcher) { read(uri, frameCount, frameMaxDimension) }

    private suspend fun read(uri: String, frameCount: Int, frameMaxDimension: Int): VideoPreview {
        val retriever = try {
            AndroidVideoReader.open(context, uri)
        } catch (error: Exception) {
            log.w(error) { "Reading a video failed" }
            return VideoPreview.Empty
        }
        return try {
            val (width, height) = AndroidVideoReader.displaySize(retriever)
            val durationMillis = AndroidVideoReader.durationMillis(retriever)
            val frames = ArrayList<ByteArray>(frameCount)
            if (durationMillis != null && frameCount > 0) {
                // Each frame from the middle of its slice, so the strip spans the whole video.
                for (index in 0 until frameCount) {
                    currentCoroutineContext().ensureActive()
                    val timeUs = (durationMillis * MICROS_PER_MILLI * (2 * index + 1)) / (2 * frameCount)
                    AndroidVideoReader.frameJpeg(retriever, timeUs, frameMaxDimension, FRAME_QUALITY)?.let(frames::add)
                }
            }
            VideoPreview(durationMillis, width, height, frames)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            log.w(error) { "Reading a video failed" }
            VideoPreview.Empty
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        const val FRAME_QUALITY = 70
        const val MICROS_PER_MILLI = 1000L
    }
}
