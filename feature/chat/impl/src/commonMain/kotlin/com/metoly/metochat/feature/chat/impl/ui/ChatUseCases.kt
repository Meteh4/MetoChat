@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.domain.connectivity.usecase.ObserveConnectivityUseCase
import com.metoly.metochat.core.domain.conversation.usecase.DeleteConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.MarkConversationReadUseCase
import com.metoly.metochat.core.domain.conversation.usecase.ObserveConversationUseCase
import com.metoly.metochat.core.domain.conversation.usecase.SetConversationArchivedUseCase
import com.metoly.metochat.core.domain.friend.usecase.BlockUserUseCase
import com.metoly.metochat.core.domain.friend.usecase.ObserveUserRelationshipUseCase
import com.metoly.metochat.core.domain.media.usecase.CancelVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.CompressVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.DownloadMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.GetOpenableFileUseCase
import com.metoly.metochat.core.domain.media.usecase.GetPlayableUrlUseCase
import com.metoly.metochat.core.domain.media.usecase.ObserveStoredMediaUseCase
import com.metoly.metochat.core.domain.media.usecase.PreviewVideoUseCase
import com.metoly.metochat.core.domain.media.usecase.SendVoiceRecordingUseCase
import com.metoly.metochat.core.domain.media.usecase.StartVoiceRecordingUseCase
import com.metoly.metochat.core.domain.message.usecase.ClearComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessageForEveryoneUseCase
import com.metoly.metochat.core.domain.message.usecase.DeleteMessagesForMeUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceTrustUseCase
import com.metoly.metochat.core.domain.message.usecase.DiscardMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.EditMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.LoadOlderMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveMessagesUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveRecentReactionsUseCase
import com.metoly.metochat.core.domain.message.usecase.ObserveTypingUsersUseCase
import com.metoly.metochat.core.domain.message.usecase.ReadComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.RetryMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SaveComposerDraftUseCase
import com.metoly.metochat.core.domain.message.usecase.SendMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageReactionUseCase
import com.metoly.metochat.core.domain.message.usecase.SetMessageStarUseCase
import com.metoly.metochat.core.domain.message.usecase.SetTypingUseCase
import com.metoly.metochat.core.domain.message.usecase.IsSealedConversationUseCase
import com.metoly.metochat.core.domain.message.usecase.UnfurlLinkUseCase
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.core.domain.message.usecase.VoteOnPollUseCase
import com.metoly.metochat.core.domain.device.GetMlsDeviceComparisonsUseCase
import com.metoly.metochat.core.domain.device.MarkMlsDeviceComparedUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetActiveConversationUseCase
import com.metoly.metochat.core.domain.notification.usecase.SetConversationMutedUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveOnlineUsersUseCase
import com.metoly.metochat.core.domain.presence.usecase.ObserveUserPresenceUseCase

/** Everything the chat screen can do, grouped to keep the ViewModel constructor readable. */
internal class ChatUseCases(
    val observeConversation: ObserveConversationUseCase,
    val observeMessages: ObserveMessagesUseCase,
    val observeTypingUsers: ObserveTypingUsersUseCase,
    val observeOnlineUsers: ObserveOnlineUsersUseCase,
    val observeUserPresence: ObserveUserPresenceUseCase,
    val loadOlderMessages: LoadOlderMessagesUseCase,
    val sendMessage: SendMessageUseCase,
    val retryMessage: RetryMessageUseCase,
    val discardMessage: DiscardMessageUseCase,
    val decryptMessage: DecryptMessageUseCase,
    val deviceTrust: DeviceTrustUseCase,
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
    val setConversationMuted: SetConversationMutedUseCase,
    val setConversationArchived: SetConversationArchivedUseCase,
    val setActiveConversation: SetActiveConversationUseCase,
    val media: ChatMediaUseCases,
    val stickers: ChatStickerUseCases,
    val peer: ChatPeerUseCases,
    val composerDraft: ChatComposerDraftUseCases,
    val unfurlLink: UnfurlLinkUseCase? = null,
    val observeRecentReactions: ObserveRecentReactionsUseCase? = null,
    /**
     * The encryption of this chat: its safety number and the user's verification of it
     * (ADR 0048 §2.2). Optional like the two above, so a test that only exercises messaging does
     * not have to stand up a key directory.
     */
    val security: ConversationSecurityUseCase? = null,
    /** Compares what the user typed with the safety number [security] shows. */
    val verifySafetyNumber: VerifySafetyNumberUseCase? = null,
    /**
     * Whether this chat seals its messages (ADR 0048, ADR 0057) — a group the server switched on
     * has no safety number and is still encrypted, so the screen asks this instead of inferring it
     * from the key state.
     */
    val sealed: IsSealedConversationUseCase? = null,
    /** MLS directory comparison and the explicit local attestation path, separate from legacy chat-key trust. */
    val getMlsDeviceComparisons: GetMlsDeviceComparisonsUseCase? = null,
    val markMlsDeviceCompared: MarkMlsDeviceComparedUseCase? = null,
)

/**
 * The unsent text of this chat: read when the screen opens, written after the typing pause, and
 * cleared once it is sent (ADR 0034). It lives on the device only, next to — never inside — the
 * outbox.
 */
internal class ChatComposerDraftUseCases(
    val read: ReadComposerDraftUseCase,
    val save: SaveComposerDraftUseCase,
    val clear: ClearComposerDraftUseCase,
)

/** The other side of a direct chat: where the signed-in user stands with them (ADR 0029). */
internal class ChatPeerUseCases(
    val observeRelationship: ObserveUserRelationshipUseCase,
    val blockUser: BlockUserUseCase,
)

/**
 * Voice messages and the files of messages — downloading what this device does not hold and
 * watching what it does — and what this device can do to a video before it is sent.
 */
internal class ChatMediaUseCases(
    val startVoiceRecording: StartVoiceRecordingUseCase,
    val sendVoiceRecording: SendVoiceRecordingUseCase,
    val cancelVoiceRecording: CancelVoiceRecordingUseCase,
    val downloadMedia: DownloadMediaUseCase,
    val observeStoredMedia: ObserveStoredMediaUseCase,
    val getPlayableUrl: GetPlayableUrlUseCase,
    val getOpenableFile: GetOpenableFileUseCase,
    val previewVideo: PreviewVideoUseCase,
    val compressVideo: CompressVideoUseCase,
)
