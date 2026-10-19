@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import android.content.Context
import co.touchlab.kermit.Logger

/** Video details from [android.media.MediaMetadataRetriever] (works for `file://`, paths and `content://`). */
internal class AndroidVideoInspector(private val context: Context) : VideoInspector {

    private val log = Logger.withTag("VideoInspector")

    override suspend fun inspect(uri: String): VideoDetails {
        val retriever = try {
            AndroidVideoReader.open(context, uri)
        } catch (error: Exception) {
            log.w(error) { "Reading a video failed" }
            return VideoDetails()
        }
        return try {
            val (width, height) = AndroidVideoReader.displaySize(retriever)
            VideoDetails(
                width = width,
                height = height,
                durationMillis = AndroidVideoReader.durationMillis(retriever),
                thumbnailJpeg = AndroidVideoReader.frameJpeg(
                    retriever,
                    timeUs = FRAME_TIME_US,
                    maxDimension = VideoDetails.THUMBNAIL_MAX_DIMENSION,
                    quality = VideoDetails.THUMBNAIL_QUALITY,
                ),
            )
        } catch (error: Exception) {
            log.w(error) { "Reading a video failed" }
            VideoDetails()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private companion object {
        /** Half a second in: the first frame is often black. */
        const val FRAME_TIME_US = 500_000L
    }
}
