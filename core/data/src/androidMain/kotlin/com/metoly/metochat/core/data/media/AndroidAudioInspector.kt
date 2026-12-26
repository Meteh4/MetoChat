@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import co.touchlab.kermit.Logger

/** Audio length from [MediaMetadataRetriever] (works for `file://`, paths and `content://`). */
internal class AndroidAudioInspector(private val context: Context) : AudioInspector {

    private val log = Logger.withTag("AudioInspector")

    override suspend fun durationMillis(uri: String): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (uri.startsWith("/")) retriever.setDataSource(uri) else retriever.setDataSource(context, uri.toUri())
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
        } catch (error: Exception) {
            log.w(error) { "Reading an audio file failed" }
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
