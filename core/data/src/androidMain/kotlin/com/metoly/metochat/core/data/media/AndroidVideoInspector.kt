package com.metoly.metochat.core.data.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import co.touchlab.kermit.Logger
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Video details from [MediaMetadataRetriever] (works for `file://`, paths and `content://`). */
internal class AndroidVideoInspector(private val context: Context) : VideoInspector {

    private val log = Logger.withTag("VideoInspector")

    override suspend fun inspect(uri: String): VideoDetails {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.startsWith("/")) retriever.setDataSource(uri) else retriever.setDataSource(context, Uri.parse(uri))
            val rotation = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0
            val rawWidth = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val rawHeight = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val sideways = rotation == 90 || rotation == 270
            VideoDetails(
                width = if (sideways) rawHeight else rawWidth,
                height = if (sideways) rawWidth else rawHeight,
                durationMillis = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                thumbnailJpeg = thumbnail(retriever),
            )
        } catch (error: Exception) {
            log.w(error) { "Reading a video failed" }
            VideoDetails()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun thumbnail(retriever: MediaMetadataRetriever): ByteArray? {
        // The frame comes rotated as displayed.
        val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                FRAME_TIME_US,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                VideoDetails.THUMBNAIL_MAX_DIMENSION,
                VideoDetails.THUMBNAIL_MAX_DIMENSION,
            )
        } else {
            retriever.getFrameAtTime(FRAME_TIME_US, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let(::downscale)
        } ?: return null
        return ByteArrayOutputStream().use { output ->
            frame.compress(Bitmap.CompressFormat.JPEG, VideoDetails.THUMBNAIL_QUALITY, output)
            frame.recycle()
            output.toByteArray()
        }
    }

    private fun downscale(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= VideoDetails.THUMBNAIL_MAX_DIMENSION) return bitmap
        val scale = VideoDetails.THUMBNAIL_MAX_DIMENSION.toFloat() / longest
        val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun MediaMetadataRetriever.int(key: Int): Int? = extractMetadata(key)?.toIntOrNull()?.takeIf { it > 0 }

    private companion object {
        /** Half a second in: the first frame is often black. */
        const val FRAME_TIME_US = 500_000L
    }
}
