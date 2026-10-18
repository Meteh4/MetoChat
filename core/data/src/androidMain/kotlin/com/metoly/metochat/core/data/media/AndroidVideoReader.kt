@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.core.graphics.scale
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Reading a video's facts and frames with [MediaMetadataRetriever], shared by the inspector and the toolkit. */
internal object AndroidVideoReader {

    /** A retriever on [uri] (`file://`, a path or `content://`); the caller releases it. */
    fun open(context: Context, uri: String): MediaMetadataRetriever = MediaMetadataRetriever().apply {
        if (uri.startsWith("/")) setDataSource(uri) else setDataSource(context, uri.toUri())
    }

    /** The displayed size (the stored size turned by the video's rotation) as (width, height); `null` when unknown. */
    fun displaySize(retriever: MediaMetadataRetriever): Pair<Int?, Int?> {
        val rotation = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0
        val rawWidth = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val rawHeight = retriever.int(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val sideways = rotation == QUARTER_TURN_DEGREES || rotation == THREE_QUARTER_TURN_DEGREES
        return if (sideways) rawHeight to rawWidth else rawWidth to rawHeight
    }

    fun durationMillis(retriever: MediaMetadataRetriever): Long? =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }

    /**
     * The frame nearest [timeUs] as a JPEG at most [maxDimension] px on its longer side, turned as
     * displayed; `null` when none could be read. Keyframes only
     * ([MediaMetadataRetriever.OPTION_CLOSEST_SYNC]): decoding to an exact frame takes a GOP per
     * frame, too slow for a strip of them.
     */
    fun frameJpeg(retriever: MediaMetadataRetriever, timeUs: Long, maxDimension: Int, quality: Int): ByteArray? {
        val option = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
        val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(timeUs, option, maxDimension, maxDimension)
        } else {
            retriever.getFrameAtTime(timeUs, option)?.let { downscale(it, maxDimension) }
        } ?: return null
        return ByteArrayOutputStream().use { output ->
            frame.compress(Bitmap.CompressFormat.JPEG, quality, output)
            frame.recycle()
            output.toByteArray()
        }
    }

    private fun downscale(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / longest
        val width = (bitmap.width * scale).roundToInt()
        val height = (bitmap.height * scale).roundToInt()
        val scaled = bitmap.scale(width, height)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private fun MediaMetadataRetriever.int(key: Int): Int? = extractMetadata(key)?.toIntOrNull()?.takeIf { it > 0 }

    private const val QUARTER_TURN_DEGREES = 90
    private const val THREE_QUARTER_TURN_DEGREES = 270
}
