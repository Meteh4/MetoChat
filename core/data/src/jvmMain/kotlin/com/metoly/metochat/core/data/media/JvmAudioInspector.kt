@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import java.io.File
import java.net.URI
import javax.sound.sampled.AudioSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Audio length from Java Sound, which reads uncompressed formats (WAV, AIFF, AU); other files are
 * sent without a length.
 */
internal object JvmAudioInspector : AudioInspector {

    private val log = Logger.withTag("AudioInspector")

    override suspend fun durationMillis(uri: String): Long? = withContext(Dispatchers.IO) {
        try {
            val file = if (uri.startsWith("file:")) File(URI(uri)) else File(uri)
            val format = AudioSystem.getAudioFileFormat(file)
            val frames = format.frameLength
            val rate = format.format.frameRate
            if (frames > 0 && rate > 0f) (frames / rate * MILLIS_PER_SECOND).toLong() else null
        } catch (error: Exception) {
            log.d(error) { "Java Sound cannot read this audio file" }
            null
        }
    }

    private const val MILLIS_PER_SECOND = 1000.0
}
