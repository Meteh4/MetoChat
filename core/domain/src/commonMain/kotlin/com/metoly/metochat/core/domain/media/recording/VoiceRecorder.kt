@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.recording

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.RecordingError
import kotlinx.coroutines.flow.Flow

/**
 * The device microphone. One recording at a time; the caller must have asked for the microphone
 * permission before [start] (it fails with [RecordingError.PermissionDenied] otherwise).
 */
public interface VoiceRecorder {

    /** `false` when this platform or device cannot record at all (the UI hides the mic). */
    public val isSupported: Boolean

    /** Input level 0..1 while recording, about ten times per second. */
    public val levels: Flow<Float>

    /** Starts a new recording, discarding one that is still running. */
    public suspend fun start(): EmptyResult<RecordingError>

    /** Finishes the recording and returns the file. */
    public suspend fun stop(): AppResult<RecordedAudio, RecordingError>

    /** Stops without keeping anything. Safe to call when nothing is recorded. */
    public suspend fun cancel()

    /** Deletes the file of a recording that will not be sent. */
    public suspend fun discard(recording: RecordedAudio)
}
