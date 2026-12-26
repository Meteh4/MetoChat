@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.model.media.RecordingError
import kotlinx.coroutines.flow.Flow

/** Starts recording a voice message. */
public class StartVoiceRecordingUseCase(private val recorder: VoiceRecorder) {

    public val isSupported: Boolean get() = recorder.isSupported

    /** Input level 0..1 while recording. */
    public val levels: Flow<Float> get() = recorder.levels

    public suspend operator fun invoke(): EmptyResult<RecordingError> =
        if (recorder.isSupported) recorder.start() else AppResult.Failure(RecordingError.Unsupported)
}
