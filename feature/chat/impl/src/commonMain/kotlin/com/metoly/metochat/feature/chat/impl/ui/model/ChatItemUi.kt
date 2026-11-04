@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/** One row of the message list, ready to render (R-PERF-8). */
@Immutable
@Serializable
internal sealed interface ChatItemUi {

    /** Stable `LazyColumn` key; never changes while a message goes from sending to seen. */
    val key: String
}

/**
 * A message bubble.
 *
 * @property clientId identifies the message for retry / delete.
 * @property messageId server id; `null` until the message is stored (it cannot be replied to,
 *   edited or reacted to before).
 * @property time e.g. "14:05".
 * @property status delivery state of the user's own messages, `null` for the peer's.
 * @property uploadProgress 0..1 while the files of an own message are prepared (a video
 *   transcoded) or upload; `null` otherwise.
 * @property reply the quoted message, `null` when this is not a reply.
 * @property isEdited the sender changed the text or caption after sending.
 * @property reactions grouped by emoji, in the order they were first given.
 * @property isFirstInGroup oldest bubble of a run of messages from the same sender.
 * @property isLastInGroup newest bubble of such a run (gets the bubble "tail").
 * @property groupReceipt who in a group has read the signed-in user's message; `null` for other
 *   people's messages, direct chats, unsent messages and deleted ones (ADR 0046).
 */
@Immutable
@Serializable
internal data class MessageItemUi(
    override val key: String,
    val clientId: String,
    val messageId: String? = null,
    val body: MessageBodyUi,
    val time: String,
    val isMine: Boolean,
    /** Sender label for incoming group messages; `null` in direct chats and on own messages. */
    val senderName: String? = null,
    val status: MessageStatusUi?,
    val uploadProgress: Float? = null,
    val reply: ReplyUi? = null,
    val isEdited: Boolean = false,
    val isStarred: Boolean = false,
    val reactions: ImmutableList<ReactionUi> = persistentListOf(),
    val isFirstInGroup: Boolean,
    val isLastInGroup: Boolean,
    val groupReceipt: GroupReceiptUi? = null,
    /** This device has no native MLS proof for this history row; actions are read-only. */
    val isRecoveredArchive: Boolean = false,
) : ChatItemUi

/**
 * The members of a group who have read one message, and those who have not (ADR 0046).
 *
 * @property seen members whose read cursor reaches the message, most recent reader first.
 * @property notSeen the other members, by name, whose cursor does not reach it yet.
 */
@Immutable
@Serializable
internal data class GroupReceiptUi(
    val seen: ImmutableList<GroupReaderUi>,
    val notSeen: ImmutableList<GroupReaderUi>,
)

/** A group member as a reader of a message: who, and the avatar to show with the name. */
@Immutable
@Serializable
internal data class GroupReaderUi(
    val userId: String,
    val name: String,
    val avatarUrl: String?,
)

/** A persisted group-membership event; deliberately separate from interactive message bubbles. */
@Immutable
@Serializable
internal data class GroupEventItemUi(
    override val key: String,
    /** The bounded MLS PNG is removed before this serializable UI row is constructed. */
    val event: GroupMembershipEvent,
    val time: String,
    val isMine: Boolean,
    /** Distinguishes an authenticated photo update from its null/removal event without bytes. */
    val photoWasSet: Boolean = false,
) : ChatItemUi

/** Heading above the first message of a day. */
@Immutable
@Serializable
internal data class DaySeparatorUi(
    override val key: String,
    val label: DateLabel,
) : ChatItemUi

@Serializable
internal enum class MessageStatusUi { Sending, Failed, Sent, Seen }

/** The image of a sticker: an uploaded picture, or a bundled sticker named by its id. */
@Immutable
@Serializable
internal sealed interface StickerUi {
    @Serializable
    data class Uploaded(val image: ImageUi) : StickerUi

    @Serializable
    data class Bundled(val id: String) : StickerUi

}

/** A poll as shown: its question and options in order. */
@Immutable
@Serializable
internal data class PollUi(
    val question: String,
    val multiple: Boolean,
    val options: ImmutableList<PollOptionUi>,
    val votesAvailable: Boolean = true,
)

/** One option of a poll, with its votes and whether the signed-in user chose it. */
@Immutable
@Serializable
internal data class PollOptionUi(
    val id: String,
    val text: String,
    val votes: Int,
    val selected: Boolean,
)

/** Display data for one stored message; system events render as non-interactive timeline rows. */
@Immutable
@Serializable
internal sealed interface MessageBodyUi {

    /**
     * @property mentions where the `@Name` tokens of the text sit, and whether they call the
     *   reader by name (ADR 0040); empty when the message mentions nobody.
     * @property links character ranges of validated `http(s)` links in [text] (ADR 0045).
     * @property linkPreview server-unfurled Open Graph card for the message's primary URL, or
     *   `null` when the message carries none or the sender dismissed it.
     */
    @Serializable
    data class Text(
        val text: String,
        val mentions: ImmutableList<MentionUi> = persistentListOf(),
        val links: ImmutableList<TextLinkUi> = persistentListOf(),
        val linkPreview: LinkPreviewUi? = null,
    ) : MessageBodyUi

    /** One photo or an album. */
    @Serializable
    data class Images(val images: ImmutableList<ImageUi>, val caption: String?) : MessageBodyUi

    /**
     * @property file what downloading the video needs; the poster frame shows until it is here.
     * @property durationLabel e.g. "1:05", `null` when unknown.
     * @property aspectRatio width / height, `null` when unknown.
     */
    @Serializable
    data class Video(
        val source: MediaSource,
        val file: MediaFileUi,
        val thumbnail: MediaSource?,
        val aspectRatio: Float?,
        val durationLabel: String?,
        val caption: String?,
    ) : MessageBodyUi

    /**
     * A voice message; [waveform] has values from 0 to 100 per bar (and can be empty).
     *
     * @property file what downloading it needs: the play control is a download control until the
     *   recording is on this device.
     */
    @Serializable
    data class Audio(
        val source: MediaSource,
        val file: MediaFileUi,
        val durationMillis: Long,
        val waveform: ImmutableList<Int>,
    ) : MessageBodyUi

    /**
     * A picked audio file (music, a recording from another app).
     *
     * @property file what downloading it needs: the play control is a download control until the
     *   file is on this device.
     * @property durationMillis its length, `null` when unknown (then read while it plays).
     * @property details e.g. "MP3 · 3.2 MB".
     */
    @Serializable
    data class AudioFile(
        val source: MediaSource,
        val file: MediaFileUi,
        val fileName: String,
        val durationMillis: Long?,
        val details: String,
        val caption: String?,
    ) : MessageBodyUi

    /** @property details e.g. "PDF · 1.2 MB". */
    @Serializable
    data class Document(
        val source: MediaSource,
        val fileName: String,
        val details: String,
        val caption: String?,
    ) : MessageBodyUi

    @Serializable
    data class Location(val latitude: Double, val longitude: Double, val label: String?) : MessageBodyUi

    /** A sticker: no bubble, just its image. */
    @Serializable
    data class Sticker(val sticker: StickerUi) : MessageBodyUi

    /** A poll: the question, its options with their votes, and whether the user can vote yet. */
    @Serializable
    data class Poll(val poll: PollUi) : MessageBodyUi

    /** Server-authored group activity; rendered as a centered, non-interactive timeline row. */
    @Serializable
    data class System(
        /** UI-only, photo bytes stripped before this serializable state is created. */
        val event: GroupMembershipEvent,
        val photoWasSet: Boolean = false,
    ) : MessageBodyUi

    /** A message kind this app version cannot show. */
    @Serializable
    data object Unsupported : MessageBodyUi

    /**
     * A sealed message this device has not opened — yet, or at all (ADR 0048 §2.3).
     *
     * It is *not* [Unsupported]: the message is perfectly well understood, its plaintext just is
     * not here. The bubble says that instead of claiming the app is out of date, which is what an
     * E2EE chat used to say for a moment on every send.
     */
    @Serializable
    data object Encrypted : MessageBodyUi

    /** Deleted for everyone by its sender. */
    @Serializable
    data object Deleted : MessageBodyUi
}

/**
 * The quote of another message, above a reply or in the composer.
 *
 * @property isFromMe the quoted message is the user's own (shown as "You").
 * @property senderName the group member who wrote the quoted message, when available.
 * @property text its text, caption or place name; empty when it has none.
 * @property detail what describes it when [text] is empty: a file name or a duration ("0:42").
 */
@Immutable
@Serializable
internal data class ReplyUi(
    val messageId: String,
    val isFromMe: Boolean,
    val senderName: String? = null,
    val kind: MessageKind,
    val text: String,
    val detail: String? = null,
    val thumbnail: MediaSource? = null,
)

/** One emoji under a bubble; [isMine]: the user gave it (tapping it removes it). */
@Immutable
@Serializable
internal data class ReactionUi(val emoji: String, val count: Int, val isMine: Boolean)

/**
 * @property file what downloading the photo needs; a photo of somebody else is fetched as soon as
 *   it is seen, and shows once its copy is on this device.
 * @property aspectRatio width / height, `null` when unknown.
 */
@Immutable
@Serializable
internal data class ImageUi(val source: MediaSource, val file: MediaFileUi, val aspectRatio: Float?)
