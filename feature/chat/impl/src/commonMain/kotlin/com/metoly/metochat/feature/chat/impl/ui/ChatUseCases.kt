package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.media.usecase.CancelVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.ImportDeviceMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.LoadRecentDeviceMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.SendVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.StartVoiceRecordingUseCase
import com.metoly.metochat.core.domain.giphy.usecase.GetGiphyStickerUseCase
import com.metoly.metochat.core.domain.giphy.usecase.LoadGiphyStickerMediaUseCase
import com.metoly.metochat.core.domain.giphy.usecase.RegisterGiphyStickerActionUseCase
import com.metoly.metochat.core.domain.giphy.usecase.SearchGiphyStickersUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.DiscardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.EditMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveTypingUsersUseCase
import com.metoly.metochat.core.domain.message.usecase.RetryMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.message.usecase.SetTypingUseCase
import com.metoly.metochat.core.domain.message.usecase.VoteOnPollUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase

/** Everything the chat screen can do, grouped to keep the ViewModel constructor readable. */
internal class ChatUseCases(
    val observeConversation: ObserveConversationUseCase,
    val observeMessages: ObserveMessagesUseCase,
    val observeTypingUsers: ObserveTypingUsersUseCase,
    val observeOnlineUsers: ObserveOnlineUsersUseCase,
    val loadOlderMessages: LoadOlderMessagesUseCase,
    val sendMessage: SendMessageUseCase,
    val retryMessage: RetryMessageUseCase,
    val discardMessage: DiscardMessageUseCase,
    val setTyping: SetTypingUseCase,
    val markConversationRead: MarkConversationReadUseCase,
    val observeConnectivity: ObserveConnectivityUseCase,
    val editMessage: EditMessageUseCase,
    val deleteMessageForEveryone: DeleteMessageForEveryoneUseCase,
    val deleteMessagesForMe: DeleteMessagesForMeUseCase,
    val setMessageReaction: SetMessageReactionUseCase,
    val setMessageStar: SetMessageStarUseCase,
    val voteOnPoll: VoteOnPollUseCase,
    val deleteConversation: DeleteConversationUseCase,
    val media: ChatMediaUseCases,
    val giphy: ChatGiphyUseCases,
)

/** Voice messages, received files and the device photo library. */
internal class ChatMediaUseCases(
    val startVoiceRecording: StartVoiceRecordingUseCase,
    val sendVoiceRecording: SendVoiceRecordingUseCase,
    val cancelVoiceRecording: CancelVoiceRecordingUseCase,
    val getPlayableUrl: GetPlayableUrlUseCase,
    val getOpenableFile: GetOpenableFileUseCase,
    val loadRecentDeviceMedia: LoadRecentDeviceMediaUseCase,
    val importDeviceMedia: ImportDeviceMediaUseCase,
)

/** GIPHY search, id resolution, uncached media loading, and action registration. */
internal class ChatGiphyUseCases(
    val search: SearchGiphyStickersUseCase,
    val getById: GetGiphyStickerUseCase,
    val loadMedia: LoadGiphyStickerMediaUseCase,
    val registerAction: RegisterGiphyStickerActionUseCase,
)
