@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media.recording

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.core.content.ContextCompat
import com.metoly.metochat.core.data.media.LocalFileStore
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope

/** AAC in an MPEG-4 container (`.m4a`): small, and played by every platform. */
internal class AndroidVoiceRecorder(
    private val context: Context,
    files: LocalFileStore,
    scope: CoroutineScope,
) : PollingVoiceRecorder(files, scope) {

    override val isSupported: Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
    override val fileExtension: String = "m4a"
    override val mimeType: String = "audio/mp4"

    @Volatile
    private var recorder: MediaRecorder? = null

    override fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override suspend fun startRecorder(path: String) {
        val newRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        recorder = newRecorder
        newRecorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(1)
            setAudioSamplingRate(SAMPLE_RATE)
            setAudioEncodingBitRate(BIT_RATE)
            setOutputFile(path)
            prepare()
            start()
        }
    }

    // Square root: closer to how loud it sounds than the raw amplitude.
    override fun currentLevel(): Float {
        val amplitude = runCatching { recorder?.maxAmplitude ?: 0 }.getOrDefault(0)
        return sqrt(amplitude / MAX_AMPLITUDE)
    }

    override suspend fun stopRecorder() {
        val current = recorder ?: error("Not recording")
        recorder = null
        try {
            current.stop()
        } finally {
            current.release()
        }
    }

    override suspend fun abortRecorder() {
        val current = recorder ?: return
        recorder = null
        runCatching { current.stop() }
        current.release()
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val BIT_RATE = 64_000
        const val MAX_AMPLITUDE = 32_767f
    }
}
