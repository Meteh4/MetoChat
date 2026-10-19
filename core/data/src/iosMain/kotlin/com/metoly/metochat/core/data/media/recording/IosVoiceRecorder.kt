@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media.recording

import com.metoly.metochat.core.data.media.LocalFileStore
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
// Wildcard: Objective-C category members (e.g. AVAudioSession.setActive) are Kotlin extensions.
import platform.AVFAudio.*
import platform.CoreAudioTypes.kAudioFormatMPEG4AAC
import platform.Foundation.NSURL

/**
 * AAC in an MPEG-4 container (`.m4a`) through [AVAudioRecorder]. The audio session switches to
 * play-and-record while recording (the voice message player switches it back to playback).
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosVoiceRecorder(
    files: LocalFileStore,
    scope: CoroutineScope,
) : PollingVoiceRecorder(files, scope) {

    override val isSupported: Boolean = true
    override val fileExtension: String = "m4a"
    override val mimeType: String = "audio/mp4"

    private var recorder: AVAudioRecorder? = null

    override fun hasPermission(): Boolean =
        AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted

    override suspend fun startRecorder(path: String) {
        val session = AVAudioSession.sharedInstance()
        check(
            session.setCategory(
                AVAudioSessionCategoryPlayAndRecord,
                withOptions = AVAudioSessionCategoryOptionDefaultToSpeaker or AVAudioSessionCategoryOptionAllowBluetooth,
                error = null,
            ),
        ) { "The audio session refused recording" }
        check(session.setActive(true, error = null)) { "The audio session could not start" }

        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatMPEG4AAC.toInt(),
            AVSampleRateKey to SAMPLE_RATE,
            AVNumberOfChannelsKey to 1,
            AVEncoderBitRateKey to BIT_RATE,
        )
        val newRecorder = AVAudioRecorder(uRL = NSURL.fileURLWithPath(path), settings = settings, error = null)
        newRecorder.meteringEnabled = true
        recorder = newRecorder
        check(newRecorder.prepareToRecord() && newRecorder.record()) { "AVAudioRecorder did not start" }
    }

    // Average power in dBFS (-160..0) mapped linearly from MIN_DECIBELS: matches perceived loudness.
    override fun currentLevel(): Float {
        val current = recorder ?: return 0f
        current.updateMeters()
        val decibels = current.averagePowerForChannel(0uL)
        return ((decibels - MIN_DECIBELS) / -MIN_DECIBELS).coerceIn(0f, 1f)
    }

    override suspend fun stopRecorder() {
        val current = recorder ?: error("Not recording")
        recorder = null
        current.stop()
        deactivateSession()
    }

    override suspend fun abortRecorder() {
        val current = recorder ?: return
        recorder = null
        current.stop()
        current.deleteRecording()
        deactivateSession()
    }

    private fun deactivateSession() {
        // Lets music paused by the recording continue.
        AVAudioSession.sharedInstance().setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
    }

    private companion object {
        const val SAMPLE_RATE = 44_100.0
        const val BIT_RATE = 64_000
        const val MIN_DECIBELS = -50f
    }
}
