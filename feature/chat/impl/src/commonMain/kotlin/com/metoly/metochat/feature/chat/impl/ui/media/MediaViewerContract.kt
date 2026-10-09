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
 * The media viewer: every photo and video of a conversation, one page each.
 *
 * @property isLoading true until the opened photo or video has been found; the pager is created
 * only then, so it starts on it.
 * @property pages newest first. The pager lays them out from right to left, so swiping to the
 * right walks back to older media, and older pages are appended without moving the current one.
 * @property startPage index of the opened item in [pages] (once loaded).
 * @property peerName how the other participant's media are titled.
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
)

/**
 * One photo or video.
 *
 * @property key stable identity across updates: the message's client id plus the file position.
 * @property isMine sent by the signed-in user (titled "You").
 * @property sentDay with [sentTime], the subtitle: "Today, 16:57", "3 October, 16:57".
 * @property canReply the message is stored and active, so the reply field is shown.
 * @property canDelete the message is stored, so "Delete" is offered.
 */
@Immutable
@Serializable
internal data class MediaPageUi(
    val key: String,
    val isMine: Boolean,
    val sentDay: DateLabel,
    val sentTime: String,
    val content: MediaContentUi,
    val canReply: Boolean,
    val canDelete: Boolean,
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
     * @property isUnavailable the URL could not be fetched.
     */
    @Serializable
    data class Video(
        val thumbnail: MediaSource?,
        val playableUri: String? = null,
        val isUnavailable: Boolean = false,
    ) : MediaContentUi
}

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

internal sealed interface MediaViewerAction {
    /** The pager came to rest on page [key]. */
    data class PageSettled(val key: String) : MediaViewerAction

    /** A video page became visible and needs its streaming URL. */
    data class ResolveVideo(val key: String) : MediaViewerAction

    /** Save page [key] to the gallery; the screen has obtained the permission. */
    data class Save(val key: String) : MediaViewerAction

    /** The user refused the permission that saving needs. */
    data object SaveAccessDenied : MediaViewerAction

    data class Share(val key: String) : MediaViewerAction

    data class Delete(val key: String) : MediaViewerAction

    data class ConfirmDeletion(val forEveryone: Boolean) : MediaViewerAction

    data object DismissDeletion : MediaViewerAction

    /** Sends [text] as a reply quoting the message of page [key]. */
    data class SendReply(val key: String, val text: String) : MediaViewerAction
}

internal sealed interface MediaViewerEffect {
    data object Saved : MediaViewerEffect

    data class SaveFailed(val error: MediaSaveError) : MediaViewerEffect

    data object SaveAccessDenied : MediaViewerEffect

    /** Open the share sheet for the local file at [path]. */
    data class ShareFile(val path: String) : MediaViewerEffect

    data object ShareFailed : MediaViewerEffect

    data class ShowMessageError(val error: MessageError) : MediaViewerEffect

    /** The reply was handed over for sending: back to the chat, where it appears. */
    data object ReplySent : MediaViewerEffect

    /** Nothing is left to show (every item was deleted). */
    data object Close : MediaViewerEffect
}
