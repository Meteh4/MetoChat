@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.media.usecase

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.ReplyPreview

/**
 * Finishes the running recording and sends it as a voice message. Recordings shorter than
 * [MessageLimits.MIN_VOICE_DURATION] are discarded ([RecordingError.TooShort]).
 */
public class SendVoiceRecordingUseCase(
    private val recorder: VoiceRecorder,
    private val sendMessage: SendMessageUseCase,
) {
    public suspend operator fun invoke(conversationId: ConversationId, replyTo: ReplyPreview? = null): EmptyResult<RecordingError> {
        val recording = when (val result = recorder.stop()) {
            is AppResult.Success -> result.data
            is AppResult.Failure -> return result
        }
        if (recording.durationMillis < MessageLimits.MIN_VOICE_DURATION.inWholeMilliseconds) {
            recorder.discard(recording)
            return AppResult.Failure(RecordingError.TooShort)
        }
        return when (sendMessage(conversationId, MessageDraft.VoiceNote(recording), replyTo)) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> {
                recorder.discard(recording)
                AppResult.Failure(RecordingError.Failed)
            }
        }
    }
}
