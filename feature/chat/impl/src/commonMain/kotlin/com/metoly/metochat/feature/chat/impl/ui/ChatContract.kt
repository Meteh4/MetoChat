@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaQuality
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.RecordingError
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.PresenceStatusLabel
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.model.ChatItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.ChatPeerUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerLinkPreviewUi
import com.metoly.metochat.feature.chat.impl.ui.model.ComposerModeUi
import com.metoly.metochat.feature.chat.impl.ui.model.ImageEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaEditorUi
import com.metoly.metochat.feature.chat.impl.ui.model.MediaFileUi
import com.metoly.metochat.feature.chat.impl.ui.model.MentionCandidateUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageActionsUi
import com.metoly.metochat.feature.chat.impl.ui.model.MessageDeletionUi
import com.metoly.metochat.feature.chat.impl.ui.model.StagedAttachmentUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoEditsUi
import com.metoly.metochat.feature.chat.impl.ui.model.VideoPreviewUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers

/**
 * Temporary editor state for creating a sticker in one of the user's packs.
 *
 * @property sourceBytes the photo as picked, decoded by the editor itself.
 * @property sourceFile where the photo came from, which the automatic cutout reads again.
 * @property canAutoCutout whether this device can find the subject by itself.
 * @property isCuttingOut whether the automatic cutout is running.
 * @property cutout the latest automatic cutout, for the editor to apply as a mask.
 */
@Immutable
@Serializable
internal data class StickerEditorUi(
    val packId: String,
    val name: String,
    @Transient val sourceBytes: ByteArray? = null,
    @Transient val sourceFile: LocalFile? = null,
    val canAutoCutout: Boolean = false,
    val isSaving: Boolean = false,
    val isCuttingOut: Boolean = false,
    @Transient val cutout: StickerCutoutUi? = null,
) {
    override fun equals(other: Any?): Boolean =
        other is StickerEditorUi &&
            packId == other.packId &&
            name == other.name &&
            sourceBytes contentEquals other.sourceBytes &&
            sourceFile == other.sourceFile &&
            canAutoCutout == other.canAutoCutout &&
            isSaving == other.isSaving &&
            isCuttingOut == other.isCuttingOut &&
            cutout == other.cutout

    override fun hashCode(): Int {
        var result = packId.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + sourceBytes.contentHashCode()
        result = 31 * result + (sourceFile?.hashCode() ?: 0)
        result = 31 * result + canAutoCutout.hashCode()
        result = 31 * result + isSaving.hashCode()
        result = 31 * result + isCuttingOut.hashCode()
        result = 31 * result + (cutout?.hashCode() ?: 0)
        return result
    }
}

/**
 * One result of the automatic cutout: the subject on a transparent background, applied by the
 * editor once per [revision] so a second run replaces the first.
 */
@Immutable
internal class StickerCutoutUi(val revision: Int, val pngBytes: ByteArray)

/** The content category of a search match, used to display an icon badge alongside the snippet. */
@Serializable
internal enum class ChatSearchResultKind {
    Text,
    Photo,
    Video,
    Audio,
    Document,
    Location,
    Poll,
}

/**
 * One match of the chat search, ready for the results list.
 *
 * @property messageId the server id of the message, which is also the key of its timeline row: the
 *   result can be found in [ChatUiState.items] once it is loaded.
 * @property senderName who wrote it, for the results of a group chat; `null` for own messages and
 *   in a direct chat, where the row needs no name.
 * @property text the matched text, `null` when this kind of message has none to show.
 * @property day the day it was sent (Today, Yesterday, "3 October"), as the timeline labels it.
 * @property time the clock time ("14:05") it was sent at.
 * @property isOwnMessage `true` when the signed-in user sent this message.
 * @property senderAvatarUrl avatar URL of the sender when known.
 * @property kind the kind of message content that matched.
 * @property detail secondary metadata such as file name, duration, or option count.
 * @property thumbnailSource optional preview image for photo or video matches.
 */
@Immutable
@Serializable
internal data class ChatSearchResultUi(
    val messageId: String,
    val senderName: String? = null,
    val text: String? = null,
    val day: DateLabel,
    val time: String,
    val isOwnMessage: Boolean = false,
    val senderAvatarUrl: String? = null,
    val kind: ChatSearchResultKind = ChatSearchResultKind.Text,
    val detail: String? = null,
    val thumbnailSource: MediaSource? = null,
)

/**
 * The search of this chat: the bar over the messages and the results it found.
 *
 * @property isActive the search bar is showing in place of the top bar and the results in place of
 *   the messages.
 * @property query the term the results belong to; it follows the box after the typing pause
 *   (R-PERF-10).
 * @property results the matches returned for [query], newest first (server for plaintext chats,
 *   the opened timeline for encrypted chats).
 * @property isLocal the search runs on this device because the chat is end-to-end encrypted; the
 *   query is not sent to the server (ADR 0054).
 * @property localHistoryLimited a local search only covers the messages already loaded in the
 *   chat; older history must be loaded there before it can be searched.
 * @property isSearching a page of results is on its way.
 * @property isLoaded a page arrived (or its request failed): until then the results are not known
 *   and the bar shows a spinner instead of "no results".
 * @property hasMore more matches are waiting (the next server page, when the search is remote).
 * @property loadMoreStatus the "next page of results" state: a spinner or a retry under the list.
 * @property failure why the last page failed, `null` when it did not.
 */
@Immutable
@Serializable
internal data class ChatSearchUi(
    val isActive: Boolean = false,
    val isLocal: Boolean = false,
    val localHistoryLimited: Boolean = false,
    val query: String = "",
    val results: ImmutableList<ChatSearchResultUi> = persistentListOf(),
    val isSearching: Boolean = false,
    val isLoaded: Boolean = false,
    val hasMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val failure: MessageError? = null,
)

/**
 * The encryption of the open chat, as the screen shows it (ADR 0048 §2.2).
 *
 * @property safetyNumber the number of this device and the peer's device; both people see the same
 *   one, which is what makes reading it out to each other mean something.
 * @property isVerified the user compared the numbers and the peer's device is no longer merely
 *   trusted on first use.
 * @property isDialogVisible the comparison dialog is open.
 * @property isMismatch what the user entered was not this chat's number.
 * @property canScanSafetyNumber this platform can read the other phone's code with the camera, so
 *   the dialog offers to scan instead of asking for thirty-two characters typed by hand.
 * @property changedSafetyNumber the number of a key the directory now publishes for the peer, when
 *   it is not the pinned one: the peer reinstalled, and the chat stays sealed until the user reads
 *   the new number to them and accepts it (ADR 0048 §2.2). `null` while the pin is current.
 * @property isKeyChangeDialogVisible the "safety number changed" dialog is open.
 */
@Immutable
@Serializable
internal data class ChatSecurityUi(
    val safetyNumber: String,
    val isVerified: Boolean = false,
    val isDialogVisible: Boolean = false,
    val isMismatch: Boolean = false,
    val changedSafetyNumber: String? = null,
    val isKeyChangeDialogVisible: Boolean = false,
    val canScanSafetyNumber: Boolean = false,
)

/**
 * @property peer `null` until the conversation is loaded; group chats carry a group title and member count.
 * @property isUnavailable the conversation does not exist or the user left it.
 * @property isLoading no messages to show yet (first load).
 * @property items newest first.
 * @property attachments picked files that go out with the next send.
 * @property mentionCandidates the other members of this group, for the composer's `@` picker
 *   (ADR 0040); empty in a direct chat.
 * @property isPeerBlocked the signed-in user has blocked the peer of this direct chat: the
 *   composer gives way to the blocked bar until they unblock (ADR 0029).
 * @property canRecordVoice this device can record voice messages (the mic button is shown).
 * @property canEditVideos this device can trim, mute and compress videos before they are sent
 *   (the media editor shows its video tools, ADR 0028).
 * @property canCompressVideos this device can reduce a video at all; where it cannot, the editor
 *   says that the video goes out as picked and gives its size (ADR 0044).
 * @property hasUnsendableVideo a staged video is known to be too large to send: the composer says
 *   so and holds the send back, instead of failing after the tap (ADR 0044 §4).
 * @property videoPreviews what was read of the staged videos: frames for the trim strip and the
 *   tiles, length and picture size; one entry per staged video, by its key.
 * @property openingDocumentKey message whose document is being downloaded to be opened.
 * @property isOffline the device has no connection: stored messages are shown, new ones wait in
 *   the outbox and go out when it returns.
 * @property composerMode replying to or editing a message.
 * @property messageActions the actions sheet of one selected message, `null` when closed.
 * @property messageDeletion the delete confirmation of a message, `null` when closed.
 * @property isDeleteChatDialogVisible the user is asked to confirm deleting the whole chat.
 * @property isMuted notifications of this chat are silenced for the user right now.
 * @property isArchived this chat sits in the user's Archive, not in their chat list (ADR 0033). A
 *   new message never brings it back, so the chat says where it is and offers the way out.
 * @property isMuteDialogVisible the user is choosing how long the chat stays silenced.
 * @property isDeletingChat the chat is being deleted (the confirmation is disabled meanwhile).
 * @property search the chat search, and the bar it shows while it is active.
 * @property pendingJumpMessageId the message the timeline must scroll to after a search result was
 *   picked; `null` when there is nothing to jump to.
 * @property votingPollIds polls whose vote is on its way to the server (the answer already shows).
 * @property security the safety number of this chat, `null` while it is not end-to-end encrypted
 *   (a legacy plaintext chat, a group, or a new chat whose peer key is not pinned yet).
 * @property isEncrypted the chat is end-to-end encrypted: no link unfurl and no server-side
 *   search; its message search runs on the opened timeline on this device (ADR 0048 §2.6,
 *   ADR 0054).
 */
@Immutable
@Serializable
internal data class ChatUiState(
    val peer: ChatPeerUi? = null,
    val isPeerOnline: Boolean = false,
    val peerPresenceStatus: PresenceStatusLabel? = null,
    val isPeerTyping: Boolean = false,
    val isUnavailable: Boolean = false,
    val isLoading: Boolean = true,
    val items: ImmutableList<ChatItemUi> = persistentListOf(),
    val canLoadOlder: Boolean = false,
    val loadOlderStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val attachments: ImmutableList<StagedAttachmentUi> = persistentListOf(),
    val mentionCandidates: ImmutableList<MentionCandidateUi> = persistentListOf(),
    val isPeerBlocked: Boolean = false,
    val canRecordVoice: Boolean = false,
    val canEditVideos: Boolean = false,
    val canCompressVideos: Boolean = false,
    val hasUnsendableVideo: Boolean = false,
    val videoPreviews: ImmutableList<VideoPreviewUi> = persistentListOf(),
    val openingDocumentKey: String? = null,
    val isOffline: Boolean = false,
    val composerMode: ComposerModeUi = ComposerModeUi.Compose,
    val composerLinkPreview: ComposerLinkPreviewUi? = null,
    val messageActions: MessageActionsUi? = null,
    val messageDeletion: MessageDeletionUi? = null,
    val isDeleteChatDialogVisible: Boolean = false,
    val isDeletingChat: Boolean = false,
    val isMuted: Boolean = false,
    val isMuteDialogVisible: Boolean = false,
    val isArchived: Boolean = false,
    val stickerPacks: ImmutableList<StickerPackUi> = persistentListOf(),
    /** Stickers sent lately, newest first; only ones that still exist in a pack or the app. */
    val recentStickers: ImmutableList<StickerRef> = persistentListOf(),
    /**
     * How far the private backup of the local packs is (ADR 0041). The picker speaks up only
     * while it is behind; nothing here blocks browsing or sending.
     */
    val stickerBackupStatus: StickerBackupStatus = StickerBackupStatus.UpToDate,
    val stickerAssets: ImmutableList<StickerAssetUi> = persistentListOf(),
    val isScreenVisible: Boolean = false,
    val activeStickerPackId: String? = null,
    val stickerEditor: StickerEditorUi? = null,
    val mediaEditor: MediaEditorUi? = null,
    val search: ChatSearchUi = ChatSearchUi(),
    val pendingJumpMessageId: String? = null,
    val votingPollIds: ImmutableList<String> = persistentListOf(),
    val security: ChatSecurityUi? = null,
    val isEncrypted: Boolean = false,
)

@Serializable
internal sealed interface ChatAction {

    /** Sends the staged attachments (with [text] as caption) or a text message. */
    @Serializable
    data class SendMessage(val text: String) : ChatAction

    /**
     * Sends a sticker at once: stickers are never staged above the composer. [ref] names the
     * library or bundled sticker it was picked from, so it is remembered among the recent ones.
     */
    @Serializable
    data class SendSticker(
        val draft: com.metoly.metochat.core.model.message.MessageDraft,
        val ref: StickerRef? = null,
    ) : ChatAction

    /** Loads the original bytes of a visible uploaded sticker so animated WebP can be rendered. */
    @Serializable
    data class LoadStickerAsset(val messageKey: String, val source: MediaSource) : ChatAction

    /** Releases sticker bytes after their bubble leaves composition. */
    @Serializable
    data class UnloadStickerAsset(val messageKey: String) : ChatAction

    /** Selects the active local pack in the sticker library. */
    @Serializable
    data class SelectStickerPack(val packId: String) : ChatAction

    /** Starts a delayed sticker backup at once instead of waiting for its next retry. */
    @Serializable
    data object RetryStickerBackup : ChatAction

    @Serializable
    data class CreateStickerPack(val name: String) : ChatAction

    @Serializable
    data class DeleteStickerPack(val packId: String) : ChatAction

    @Serializable
    data class RenameStickerPack(val packId: String, val name: String) : ChatAction

    /** Keeps a sticker received in the chat in one of the user's packs. */
    @Serializable
    data class SaveStickerToPack(val packId: String, val source: MediaSource, val name: String) : ChatAction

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

    /** Runs the device's automatic cutout on the editor's photo; the editor applies the result. */
    data object RemoveStickerBackground : ChatAction

    /** Saves the image produced by the sticker editor into its selected local pack. */
    @Serializable
    data class SaveStickerEdits(val packId: String, val name: String, val pngBytes: ByteArray) : ChatAction {
        override fun equals(other: Any?): Boolean =
            other is SaveStickerEdits &&
                packId == other.packId &&
                name == other.name &&
                pngBytes.contentEquals(other.pngBytes)

        override fun hashCode(): Int {
            var result = packId.hashCode()
            result = 31 * result + name.hashCode()
            result = 31 * result + pngBytes.contentHashCode()
            return result
        }
    }

    @Serializable
    data object CancelStickerEditor : ChatAction

    /** Creates a poll at once: polls are stored by the server, never staged above the composer. */
    @Serializable
    data class SendPoll(val draft: com.metoly.metochat.core.model.message.MessageDraft.Poll) : ChatAction

    /** Votes on a poll: [optionIds] replace the earlier choices; an empty list withdraws the vote. */
    data class VoteOnPoll(val messageId: String, val optionIds: List<String>) : ChatAction

    /**
     * The composer text changed (not held in the state: R-PERF-10). It drives the typing indicator
     * and, after a pause, the stored draft of the chat ([ChatEffect.RestoreComposerDraft] brings it
     * back — ADR 0034).
     */
    @Serializable
    data class InputChanged(val text: String) : ChatAction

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

    /** Moves staged file [key] to position [toIndex] among the staged files (a drag in the editor's strip). */
    @Serializable
    data class MoveAttachment(val key: String, val toIndex: Int) : ChatAction

    /** Opens the media editor on staged file [key], or on the first staged photo or video. */
    @Serializable
    data class OpenMediaEditor(val key: String? = null) : ChatAction

    /** Closes the media editor; the files stay staged above the composer. */
    @Serializable
    data object CloseMediaEditor : ChatAction

    /** Staged photo [key] now shows [edits], rendered into [rendered]; the picked photo is kept as the original. */
    @Serializable
    data class ApplyImageEdits(val key: String, val edits: ImageEditsUi, val rendered: LocalFile) : ChatAction

    /** Staged photo [key] goes back to the picked photo. */
    @Serializable
    data class ClearImageEdits(val key: String) : ChatAction

    @Serializable
    data class SetAttachmentQuality(val key: String, val quality: MediaQuality) : ChatAction

    /** Staged video [key] is sent cut and muted as [edits] say; `null` sends it whole, with its sound. */
    @Serializable
    data class SetVideoEdits(val key: String, val edits: VideoEditsUi?) : ChatAction

    /** Reads staged video [key] again for the editor's video tools when its preview is missing. */
    @Serializable
    data class LoadVideoPreview(val key: String) : ChatAction

    /** Start recording a voice message; the microphone permission is already granted. */
    @Serializable
    data object StartRecording : ChatAction

    /** Finish the recording: send it, or throw it away. */
    @Serializable
    data class StopRecording(val send: Boolean) : ChatAction

    @Serializable
    data object MicrophonePermissionDenied : ChatAction

    /**
     * Fetch a message's file onto this device, so it plays, opens and shows without a connection:
     * what a bubble's download control asks for, and what a photo asks for as soon as it is seen.
     * Progress goes to `MediaDownloads` (one bubble reads it) rather than through an effect, and a
     * file that is already here or already arriving is ignored.
     *
     * @property isAutomatic a photo fetched because it is on screen, not because the user asked:
     *   these wait their turn behind a small number of permits and fail quietly.
     */
    @Serializable
    data class DownloadMedia(
        val source: MediaSource,
        val file: MediaFileUi,
        val isAutomatic: Boolean = false,
    ) : ChatAction

    /** Play the voice message of message [key]: its file arrives as [ChatEffect.PlayAudio]. */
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

    /** Throws away an own message that is not stored yet (failed, or canceled while uploading). */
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

    /** Dismisses the unfurled link preview card above the composer for the URL currently typed. */
    @Serializable
    data object DismissComposerLinkPreview : ChatAction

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

    /** Shows this chat's safety number, for comparing it with the peer (ADR 0048 §2.2). */
    @Serializable
    data object OpenSecurityDialog : ChatAction

    @Serializable
    data object DismissSecurityDialog : ChatAction

    /** The number the user read off the peer's screen; trusted when it matches. */
    @Serializable
    data class VerifySafetyNumber(val entered: String) : ChatAction

    /**
     * The peer published a new key (a reinstall on their side) and the user read the new safety
     * number off their screen: pin it, and open the rows that were sealed against the old one.
     */
    @Serializable
    data object AcceptPeerKeyChange : ChatAction

    /** Leaves the pin as it is: the chat stays sealed until the change is accepted. */
    @Serializable
    data object DismissPeerKeyChange : ChatAction

    /**
     * Opens the native camera sheet to read the other phone's safety number instead of typing it.
     * The labels are resolved from Compose Resources before they cross into a native sheet.
     */
    @Serializable
    data class ScanSafetyNumber(
        val accentArgb: Long,
        val title: String,
        val subtitle: String,
        val cancelLabel: String,
    ) : ChatAction

    /** Silences notifications of this chat for [duration]. */
    @Serializable
    data class MuteConversation(val duration: MuteDuration) : ChatAction

    /** Switches notifications of this chat back on. */
    @Serializable
    data object UnmuteConversation : ChatAction

    /**
     * Brings this chat back from the Archive to the chat list (ADR 0033). Archiving is durable, so
     * the chat screen is where the user is told it happened — a notification tap lands here.
     */
    @Serializable
    data object UnarchiveConversation : ChatAction

    @Serializable
    data object RequestChatDeletion : ChatAction

    @Serializable
    data object ConfirmChatDeletion : ChatAction

    @Serializable
    data object DismissChatDeletion : ChatAction

    /** The screen is resumed (`true`) or paused; messages are marked as read only while visible. */
    @Serializable
    data class VisibilityChanged(val isVisible: Boolean) : ChatAction

    /** "Search messages" in the overflow menu: the glass search bar replaces the top bar. */
    @Serializable
    data object OpenSearch : ChatAction

    /** Lifts the block on the peer of this direct chat (ADR 0029). */
    @Serializable
    data object UnblockPeer : ChatAction

    /** The X of the search bar: the search closes and the messages come back. */
    @Serializable
    data object CloseSearch : ChatAction

    /**
     * The search box text settled on [query] (the keystrokes stay in the field, R-PERF-10): an
     * empty one clears the results, a new one restarts from the newest matches.
     */
    @Serializable
    data class SearchQueryChanged(val query: String) : ChatAction

    /** The results list reached its end: asks for the next page of matches. */
    @Serializable
    data object LoadMoreSearchResults : ChatAction

    /** Asks again for the page of results that failed. */
    @Serializable
    data object RetrySearch : ChatAction

    /** The user picked the result [messageId]: the search closes and the chat jumps to it. */
    @Serializable
    data class OpenSearchResult(val messageId: String) : ChatAction

    /** The timeline reached the message the search jumped to (or the user was told it is gone). */
    @Serializable
    data object SearchJumpHandled : ChatAction

    /**
     * "Forward" in the actions sheet of message [key]: the picker opens (ADR 0005 §8). The picker
     * itself forwards and reports — this screen only leads to it, like the location picker sends
     * its own message.
     */
    @Serializable
    data class RequestForward(val key: String) : ChatAction
}

@Serializable
internal sealed interface ChatEffect {

    @Serializable
    data class ShowMessageError(val error: MessageError) : ChatEffect

    @Serializable
    data class ShowConversationError(val error: ConversationError) : ChatEffect

    /** E2EE: at least one ciphertext in this chat could not be decrypted. */
    @Serializable
    data object ShowDecryptionError : ChatEffect

    /** E2EE: the sender's device key is not yet trusted. */
    @Serializable
    data class KeyUntrusted(val messageId: String, val deviceId: String) : ChatEffect

    /**
     * E2EE: the camera could not be used to read the peer's safety number — no permission, no
     * camera, or no scanner on this platform. The comparison can still be typed.
     */
    @Serializable
    data object SafetyNumberScanUnavailable : ChatEffect

    /** Notifications of this chat were silenced ([isMuted]), or switched back on. */
    @Serializable
    data class ConversationMuteChanged(val isMuted: Boolean) : ChatEffect

    /** The block on the peer was lifted: messaging is open again. */
    data object PeerUnblocked : ChatEffect

    @Serializable
    data class ShowRecordingError(val error: RecordingError) : ChatEffect

    @Serializable
    data class ShowMediaError(val error: MediaError) : ChatEffect

    @Serializable
    data object ShowNoAppForDocument : ChatEffect

    @Serializable
    data class ShowStickerLibraryError(val error: StickerLibraryError) : ChatEffect

    /** The editor's sticker is in [packId]; the screen returns to the library on that pack. */
    @Serializable
    data class StickerSaved(val packId: String) : ChatEffect

    /** A sticker from the chat was kept in the pack named [packName]. */
    @Serializable
    data class StickerAddedToPack(val packName: String) : ChatEffect

    /** Imported sticker files are in their pack (some may have been left out as unreadable). */
    @Serializable
    data class StickersImported(val count: Int, val skipped: Int) : ChatEffect

    @Serializable
    data object StickerRemoved : ChatEffect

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

    /**
     * Put [text] into the message field without focusing it: the draft this conversation kept is
     * back, and the field waits for the user's next tap (ADR 0034).
     */
    @Serializable
    data class RestoreComposerDraft(val text: String) : ChatEffect

    /** Forward the message with [messageId]: the picker shows (ADR 0005 §8). */
    @Serializable
    data class RequestForward(val messageId: String) : ChatEffect

    /** The chat was deleted; the screen closes. */
    @Serializable
    data object ChatDeleted : ChatEffect
}
