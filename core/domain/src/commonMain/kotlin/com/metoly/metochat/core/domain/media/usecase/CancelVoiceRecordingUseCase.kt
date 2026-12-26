@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.domain.media.recording.VoiceRecorder

/** Stops recording without sending anything. */
public class CancelVoiceRecordingUseCase(private val recorder: VoiceRecorder) {
    public suspend operator fun invoke(): Unit = recorder.cancel()
}
