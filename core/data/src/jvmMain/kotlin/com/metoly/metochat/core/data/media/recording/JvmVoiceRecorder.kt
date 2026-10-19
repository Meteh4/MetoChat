@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media.recording

import com.metoly.metochat.core.data.media.LocalFileStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Desktop recording with Java Sound: 16 kHz mono PCM, saved as WAV (no AAC encoder in the JDK).
 * About 1.9 MB per minute, so the longest voice message stays far below the upload limit.
 */
internal class JvmVoiceRecorder(
    files: LocalFileStore,
    scope: CoroutineScope,
) : PollingVoiceRecorder(files, scope) {

    private val format = AudioFormat(SAMPLE_RATE, BITS_PER_SAMPLE, 1, true, false)
    private val lineInfo = DataLine.Info(TargetDataLine::class.java, format)

    override val isSupported: Boolean = runCatching { AudioSystem.isLineSupported(lineInfo) }.getOrDefault(false)
    override val fileExtension: String = "wav"
    override val mimeType: String = "audio/wav"

    private class Capture(val line: TargetDataLine, val rawFile: File, val target: File, val reader: Thread)

    @Volatile
    private var capture: Capture? = null

    @Volatile
    private var peak: Float = 0f

    // The operating system asks for microphone access itself when the line opens.
    override fun hasPermission(): Boolean = true

    override suspend fun startRecorder(path: String): Unit = withContext(Dispatchers.IO) {
        val target = File(path)
        val rawFile = File(target.parentFile, "${target.name}.pcm")
        val line = AudioSystem.getLine(lineInfo) as TargetDataLine
        line.open(format)
        line.start()
        val output = FileOutputStream(rawFile)
        val reader = thread(name = "voice-recorder", isDaemon = true) { pump(line, output) }
        capture = Capture(line, rawFile, target, reader)
    }

    private fun pump(line: TargetDataLine, output: OutputStream) {
        val buffer = ByteArray(BUFFER_BYTES)
        output.use {
            while (true) {
                val read = line.read(buffer, 0, buffer.size)
                if (read <= 0) break
                it.write(buffer, 0, read)
                peak = maxOf(peak, rms(buffer, read))
            }
        }
    }

    override fun currentLevel(): Float {
        val level = peak
        peak = 0f
        return sqrt(level)
    }

    override suspend fun stopRecorder(): Unit = withContext(Dispatchers.IO) {
        val current = capture ?: error("Not recording")
        capture = null
        finish(current)
        try {
            val frames = current.rawFile.length() / format.frameSize
            check(frames > 0) { "Nothing was recorded" }
            AudioInputStream(current.rawFile.inputStream().buffered(), format, frames).use { audio ->
                AudioSystem.write(audio, AudioFileFormat.Type.WAVE, current.target)
            }
        } finally {
            current.rawFile.delete()
        }
    }

    override suspend fun abortRecorder(): Unit = withContext(Dispatchers.IO) {
        val current = capture ?: return@withContext
        capture = null
        runCatching { finish(current) }
        current.rawFile.delete()
    }

    /** Stops the line; the reader thread then sees the end of the stream and closes the file. */
    private fun finish(current: Capture) {
        current.line.stop()
        current.line.close()
        current.reader.join(READER_JOIN_TIMEOUT_MS)
    }

    /** Root-mean-square of little-endian 16-bit samples, from 0 to 1. */
    private fun rms(buffer: ByteArray, length: Int): Float {
        var sum = 0.0
        val samples = length / 2
        for (index in 0 until samples) {
            val low = buffer[index * 2].toInt() and 0xFF
            val sample = (buffer[index * 2 + 1].toInt() shl 8) or low
            sum += sample.toDouble() * sample
        }
        return if (samples == 0) 0f else (sqrt(sum / samples) / Short.MAX_VALUE).toFloat().coerceIn(0f, 1f)
    }

    private companion object {
        const val SAMPLE_RATE = 16_000f
        const val BITS_PER_SAMPLE = 16
        const val BUFFER_BYTES = 3_200 // 100 ms
        const val READER_JOIN_TIMEOUT_MS = 2_000L
    }
}
