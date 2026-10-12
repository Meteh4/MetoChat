@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.media.MediaLibraryError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers

/** Temporary editor state for creating a sticker in one of the user's packs. */
@Immutable
@Serializable
internal data class StickerEditorUi(
    val packId: String,
    val name: String,
    @Transient val sourceBytes: ByteArray? = null,
    val isSaving: Boolean = false,
)

/**
 * @property peer `null` until the conversation is loaded; group chats carry a group title and member count.
 * @property isUnavailable the conversation does not exist or the user left it.
 * @property isLoading no messages to show yet (first load).
 * @property items newest first.
 * @property attachments picked files that go out with the next send.
 * @property canRecordVoice this device can record voice messages (the mic button is shown).
 * @property openingDocumentKey message whose document is being downloaded to be opened.
 * @property isOffline the device has no connection: stored messages are shown, new ones wait in
 *   the outbox and go out when it returns.
 * @property composerMode replying to or editing a message.
 * @property messageActions the actions sheet of one selected message, `null` when closed.
 * @property messageDeletion the delete confirmation of a message, `null` when closed.
 * @property isDeleteChatDialogVisible the user is asked to confirm deleting the whole chat.
 * @property isMuted notifications of this chat are silenced for the user right now.
 * @property isMuteDialogVisible the user is choosing how long the chat stays silenced.
 * @property isDeletingChat the chat is being deleted (the confirmation is disabled meanwhile).
 * @property recentMedia the recent photos of the attachment panel.
 * @property selectedRecentMedia recent photos staged as attachments, in staging order (their
 *   number in the panel).
 * @property importingRecentMedia recent photos being prepared for staging (e.g. downloaded from
 *   iCloud).
 */
@Immutable
@Serializable
internal data class ChatUiState(
    val peer: ChatPeerUi? = null,
    val isPeerOnline: Boolean = false,
    val isPeerTyping: Boolean = false,
    val isUnavailable: Boolean = false,
    val isLoading: Boolean = true,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
    val loadOlderStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val attachments: ImmutableList<StagedAttachmentUi> = persistentListOf(),
    val canRecordVoice: Boolean = false,
    val openingDocumentKey: String? = null,
    val isOffline: Boolean = false,
    val composerMode: ComposerModeUi = ComposerModeUi.Compose,
    val messageActions: MessageActionsUi? = null,
    val messageDeletion: MessageDeletionUi? = null,
    val isDeleteChatDialogVisible: Boolean = false,
    val isDeletingChat: Boolean = false,
    val isMuted: Boolean = false,
    val isMuteDialogVisible: Boolean = false,
    val recentMedia: RecentMediaUi = RecentMediaUi.Hidden,
    val selectedRecentMedia: ImmutableList<String> = persistentListOf(),
    val importingRecentMedia: ImmutableList<String> = persistentListOf(),
    val stickerPacks: ImmutableList<StickerPackUi> = persistentListOf(),
    val stickerAssets: ImmutableList<StickerAssetUi> = persistentListOf(),
    val isScreenVisible: Boolean = false,
    val activeStickerPackId: String? = null,
    val stickerEditor: StickerEditorUi? = null,
)

@Serializable
internal sealed interface ChatAction {

    /** Sends the staged attachments (with [text] as caption) or a text message. */
    @Serializable
    data class SendMessage(val text: String) : ChatAction

    /** Sends a sticker at once: stickers are never staged above the composer. */
    @Serializable
    data class SendSticker(val draft: com.metoly.metochat.core.model.message.MessageDraft) : ChatAction

    /** Loads the original bytes of a visible uploaded sticker so animated WebP can be rendered. */
    @Serializable
    data class LoadStickerAsset(val messageKey: String, val source: MediaSource) : ChatAction

    /** Releases sticker bytes after their bubble leaves composition. */
    @Serializable
    data class UnloadStickerAsset(val messageKey: String) : ChatAction

    /** Selects the active local pack in the sticker library. */
    @Serializable
    data class SelectStickerPack(val packId: String) : ChatAction

    @Serializable
    data class CreateStickerPack(val name: String) : ChatAction

    @Serializable
    data class DeleteStickerPack(val packId: String) : ChatAction

    /** Imports files copied from the system picker into the selected device-local pack. */
    @Serializable
    data class ImportStickerFiles(
        val packId: String,
        val files: List<LocalFile>,
        val unreadableCount: Int = 0,
    ) : ChatAction

    @Serializable
    data class RemoveSticker(val packId: String, val stickerId: String) : ChatAction

    /** Loads a photo into the sticker editor; it is not changed or saved until the user confirms. */
    @Serializable
    data class CreateStickerFromPhoto(val packId: String, val file: LocalFile) : ChatAction

    /** Saves the image produced by the sticker editor into its selected local pack. */
    @Serializable
    data class SaveStickerEdits(val packId: String, val name: String, val pngBytes: ByteArray) : ChatAction

    @Serializable
    data object CancelStickerEditor : ChatAction

    /** Creates a poll at once: polls are stored by the server, never staged above the composer. */
    @Serializable
    data class SendPoll(val draft: com.metoly.metochat.core.model.message.MessageDraft.Poll) : ChatAction

    /** Votes on a poll: [optionIds] replace the earlier choices; an empty list withdraws the vote. */
    data class VoteOnPoll(val messageId: String, val optionIds: List<String>) : ChatAction

    /** The composer text changed (not stored: R-PERF-10); drives the typing indicator. */
    @Serializable
    data class InputChanged(val hasText: Boolean) : ChatAction

    /**
     * Files picked by the user from [source] (which decides how they are sent).
     * [unreadableCount] files could not be read and were left out.
     */
    @Serializable
    data class AttachFiles(
        val files: List<LocalFile>,
        val source: AttachSource,
        val unreadableCount: Int = 0,
    ) : ChatAction

    @Serializable
    data class RemoveAttachment(val key: String) : ChatAction

    /** Start recording a voice message; the microphone permission is already granted. */
    @Serializable
    data object StartRecording : ChatAction

    /** Finish the recording: send it, or throw it away. */
    @Serializable
    data class StopRecording(val send: Boolean) : ChatAction

    @Serializable
    data object MicrophonePermissionDenied : ChatAction

    /** Play the voice message of message [key]: its URL arrives as [ChatEffect.PlayAudio]. */
    @Serializable
    data class PrepareAudio(val key: String, val source: MediaSource) : ChatAction

    /** Open the document of message [key] in another app (downloading it first if needed). */
    @Serializable
    data class OpenDocument(val key: String, val source: MediaSource, val fileName: String) : ChatAction

    /** No app on the device could open a document. */
    @Serializable
    data object DocumentNotOpenable : ChatAction

    @Serializable
    data object LoadOlderMessages : ChatAction

    /** Loading older messages failed; the user asks again. */
    @Serializable
    data object RetryLoadOlderMessages : ChatAction

    @Serializable
    data class RetryMessage(val clientId: String) : ChatAction

    /** Throws away an own message that is not stored yet (failed, or cancelled while uploading). */
    @Serializable
    data class DeleteMessage(val clientId: String) : ChatAction

    /** The "more actions" button for a single selected message [key]. */
    @Serializable
    data class OpenMessageActions(val key: String) : ChatAction

    /** Removes the selected stored messages for this user and discards selected failed outbox items. */
    @Serializable
    data class DeleteSelectedMessages(val keys: List<String>) : ChatAction

    /** Stars or unstars all selected stored messages. */
    @Serializable
    data class ToggleSelectedStars(val keys: List<String>, val starred: Boolean) : ChatAction

    @Serializable
    data object DismissMessageActions : ChatAction

    /** Reacts with [emoji], or removes the reaction when it is already the user's. */
    @Serializable
    data class ToggleReaction(val messageId: String, val emoji: String) : ChatAction
    data class ToggleStar(val messageId: String, val starred: Boolean) : ChatAction

    /** Swipe or "Reply": the next message quotes message [key]. */
    @Serializable
    data class StartReply(val key: String) : ChatAction

    /** "Edit": the field gets the text of message [messageId] ([ChatEffect.FillComposer]). */
    @Serializable
    data class StartEdit(val messageId: String) : ChatAction

    /** Closes the reply / edit bar above the field. */
    @Serializable
    data object CancelComposerMode : ChatAction

    /** "Delete" in the actions sheet of message [key]. */
    @Serializable
    data class RequestMessageDeletion(val key: String) : ChatAction

    /** Confirms [ChatUiState.messageDeletion]: removes it from this device only, or for everyone. */
    @Serializable
    data class ConfirmMessageDeletion(val forEveryone: Boolean) : ChatAction

    @Serializable
    data object DismissMessageDeletion : ChatAction

    /** Opens the choice of how long notifications of this chat stay off. */
    @Serializable
    data object OpenMuteDialog : ChatAction

    @Serializable
    data object DismissMuteDialog : ChatAction

    /** Silences notifications of this chat for [duration]. */
    @Serializable
    data class MuteConversation(val duration: MuteDuration) : ChatAction

    /** Switches notifications of this chat back on. */
    @Serializable
    data object UnmuteConversation : ChatAction

    @Serializable
    data object RequestChatDeletion : ChatAction

    @Serializable
    data object ConfirmChatDeletion : ChatAction

    @Serializable
    data object DismissChatDeletion : ChatAction

    /** The attachment panel opened (or the photo access changed): (re)loads the recent photos. */
    @Serializable
    data object LoadRecentMedia : ChatAction

    /** The user refused access to their photos. */
    @Serializable
    data object PhotoAccessDenied : ChatAction

    /** Tapping recent photo [id]: stages it as an attachment, or removes it when it is staged. */
    @Serializable
    data class ToggleRecentMedia(val id: String) : ChatAction

    /** The screen is resumed (`true`) or paused; messages are marked as read only while visible. */
    @Serializable
    data class VisibilityChanged(val isVisible: Boolean) : ChatAction
}

@Serializable
internal sealed interface ChatEffect {

    @Serializable
    data class ShowMessageError(val error: MessageError) : ChatEffect

    @Serializable
    data class ShowConversationError(val error: ConversationError) : ChatEffect

    /** Notifications of this chat were silenced ([isMuted]), or switched back on. */
    @Serializable
    data class ConversationMuteChanged(val isMuted: Boolean) : ChatEffect

    @Serializable
    data class ShowRecordingError(val error: RecordingError) : ChatEffect

    @Serializable
    data class ShowMediaError(val error: MediaError) : ChatEffect

    @Serializable
    data object ShowNoAppForDocument : ChatEffect

    @Serializable
    data class ShowMediaLibraryError(val error: MediaLibraryError) : ChatEffect

    @Serializable
    data class ShowStickerLibraryError(val error: StickerLibraryError) : ChatEffect

    /** The voice message of message [key] cannot be played. */
    @Serializable
    data class AudioUnavailable(val key: String, val error: MediaError) : ChatEffect

    /** Start playing the voice message of message [key] from [uri]. */
    @Serializable
    data class PlayAudio(val key: String, val uri: String) : ChatEffect

    /** Open the local file at [path] with the default app. */
    @Serializable
    data class OpenFile(val path: String) : ChatEffect

    /** Put [text] into the message field and focus it (editing starts, or a failed edit is kept). */
    @Serializable
    data class FillComposer(val text: String) : ChatEffect

    /** The chat was deleted; the screen closes. */
    @Serializable
    data object ChatDeleted : ChatEffect
}
