@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSaveError
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * The media viewer: every photo, video, voice message and audio file of a conversation, one page
 * each.
 *
 * @property isLoading true until the opened item has been found; the pager is created
 * only then, so it starts on it.
 * @property pages newest first. The pager lays them out from right to left, so swiping to the
 * right walks back to older media, and older pages are appended without moving the current one.
 * @property startPage index of the opened item in [pages] (once loaded).
 * @property peerName fallback label for another participant's media when no group-member name is available.
 * @property deletion the delete confirmation on screen, if any.
 * @property busyKeys pages with a save or share in progress (the menu disables both meanwhile).
 */
@Immutable
@Serializable
internal data class MediaViewerUiState(
    val isLoading: Boolean = true,
    val pages: ImmutableList<MediaPageUi> = persistentListOf(),
    val startPage: Int = 0,
    val peerName: String = "",
    val deletion: MediaDeletionUi? = null,
    val busyKeys: ImmutableList<String> = persistentListOf(),
    val isOffline: Boolean = false,
)

/**
 * One photo, video, voice message or audio file.
 *
 * @property key stable identity across updates: the message's client id plus the file position.
 * @property isMine sent by the signed-in user (titled "You").
 * @property senderName the group member who sent this media, when available.
 * @property sentDay with [sentTime], the subtitle: "Today, 16:57", "3 October, 16:57".
 * @property canReply the message is stored and active, so the reply field is shown.
 * @property canDelete the message is stored, so "Delete" is offered.
 * @property isSavedToDevice this file was already saved to the device's gallery, so the menu says
 *   so instead of offering to save it a second time (ADR 0014).
 */
@Immutable
@Serializable
internal data class MediaPageUi(
    val key: String,
    val isMine: Boolean,
    val senderName: String? = null,
    val sentDay: DateLabel,
    val sentTime: String,
    val content: MediaContentUi,
    val canReply: Boolean,
    val canDelete: Boolean,
    val isSavedToDevice: Boolean = false,
)

@Immutable
@Serializable
internal sealed interface MediaContentUi {

    /** [width] and [height] (displayed pixels) are `null` while unknown. */
    @Serializable
    data class Photo(val source: MediaSource, val width: Int?, val height: Int?) : MediaContentUi

    /**
     * @property thumbnail shown until the first frame is ready.
     * @property playableUri `null` while the streaming URL is fetched.
     * @property isUnavailable the URL could not be fetched; [failure] says why, and tapping the
     *   page asks again.
     */
    @Serializable
    data class Video(
        val thumbnail: MediaSource?,
        val playableUri: String? = null,
        val isUnavailable: Boolean = false,
        val failure: MediaPlaybackFailure? = null,
    ) : MediaContentUi

    /**
     * A voice message ([isVoice]) or an audio file, played on its page.
     *
     * @property fileName the audio file's name; `null` for voice messages.
     * @property durationMillis `null` while unknown (the player reports it once playing).
     * @property details e.g. "MP3 · 3.2 MB"; empty for voice messages.
     * @property waveform loudness bars of a voice message (0..100), empty otherwise.
     * @property playableUri `null` while the streaming URL is fetched.
     * @property isUnavailable the URL could not be fetched.
     */
    @Serializable
    data class Audio(
        val isVoice: Boolean,
        val fileName: String?,
        val durationMillis: Long?,
        val details: String,
        val waveform: ImmutableList<Int>,
        val playableUri: String? = null,
        val isUnavailable: Boolean = false,
        val failure: MediaPlaybackFailure? = null,
    ) : MediaContentUi
}

/**
 * Why a video or a sound page has no URL to play: the network it needed, the file the bucket no
 * longer holds, or something else. The page says which and offers the request again — a page that
 * failed once must not stay unusable for as long as the viewer is open.
 */
@Serializable
internal enum class MediaPlaybackFailure { Network, NotFound, Unknown }

/**
 * Confirmation of deleting the message of page [key].
 *
 * @property albumSize photos of the message (> 1: the dialog says they all go).
 */
@Immutable
@Serializable
internal data class MediaDeletionUi(
    val key: String,
    val messageId: String,
    val canDeleteForEveryone: Boolean,
    val albumSize: Int,
)

@Serializable
internal sealed interface MediaViewerAction {
    /** The pager came to rest on page [key]. */
    @Serializable
    data class PageSettled(val key: String) : MediaViewerAction

    /**
     * A video, voice or audio page became visible and needs its streaming URL; asking again after
     * a failure is the user's retry.
     */
    @Serializable
    data class ResolvePlayback(val key: String) : MediaViewerAction

    /**
     * Save page [key]: photos and videos to the gallery (the screen has obtained the permission),
     * sound through the system's file-saving dialog ([MediaViewerEffect.SaveFileAs]).
     */
    @Serializable
    data class Save(val key: String) : MediaViewerAction

    /** The user refused the permission that saving needs. */
    @Serializable
    data object SaveAccessDenied : MediaViewerAction

    @Serializable
    data class Share(val key: String) : MediaViewerAction

    @Serializable
    data class Delete(val key: String) : MediaViewerAction

    @Serializable
    data class ConfirmDeletion(val forEveryone: Boolean) : MediaViewerAction

    @Serializable
    data object DismissDeletion : MediaViewerAction

    /** Sends [text] as a reply quoting the message of page [key]. */
    @Serializable
    data class SendReply(val key: String, val text: String) : MediaViewerAction
}

@Serializable
internal sealed interface MediaViewerEffect {
    @Serializable
    data object Saved : MediaViewerEffect

    @Serializable
    data class SaveFailed(val error: MediaSaveError) : MediaViewerEffect

    @Serializable
    data object SaveAccessDenied : MediaViewerEffect

    /**
     * Let the user pick where the local file at [path] is saved, suggesting [fileName]; the screen
     * then copies it there.
     */
    @Serializable
    data class SaveFileAs(val path: String, val fileName: String) : MediaViewerEffect

    /** Open the share sheet for the local file at [path]. */
    @Serializable
    data class ShareFile(val path: String) : MediaViewerEffect

    @Serializable
    data object ShareFailed : MediaViewerEffect

    @Serializable
    data class ShowMessageError(val error: MessageError) : MediaViewerEffect

    /** The reply was handed over for sending: back to the chat, where it appears. */
    @Serializable
    data object ReplySent : MediaViewerEffect

    /** Nothing is left to show (every item was deleted). */
    @Serializable
    data object Close : MediaViewerEffect
}
