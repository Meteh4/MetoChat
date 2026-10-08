@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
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
 * @property time e.g. "14:05".
 * @property status delivery state of the user's own messages, `null` for the peer's.
 * @property uploadProgress 0..1 while the files of an own message upload; `null` otherwise.
 * @property isFirstInGroup oldest bubble of a run of messages from the same sender.
 * @property isLastInGroup newest bubble of such a run (gets the bubble "tail").
 */
@Immutable
@Serializable
internal data class MessageItemUi(
    override val key: String,
    val clientId: String,
    val body: MessageBodyUi,
    val time: String,
    val isMine: Boolean,
    val status: MessageStatusUi?,
    val uploadProgress: Float? = null,
    val isFirstInGroup: Boolean,
    val isLastInGroup: Boolean,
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

/** What a bubble shows, one subtype per message kind. */
@Immutable
@Serializable
internal sealed interface MessageBodyUi {

    @Serializable
    data class Text(val text: String) : MessageBodyUi

    /** One photo or an album. */
    @Serializable
    data class Images(val images: ImmutableList<ImageUi>, val caption: String?) : MessageBodyUi

    /**
     * @property durationLabel e.g. "1:05", `null` when unknown.
     * @property aspectRatio width / height, `null` when unknown.
     */
    @Serializable
    data class Video(
        val source: MediaSource,
        val thumbnail: MediaSource?,
        val aspectRatio: Float?,
        val durationLabel: String?,
        val caption: String?,
    ) : MessageBodyUi

    /** A voice message; [waveform] has 0..100 per bar (may be empty). */
    @Serializable
    data class Audio(
        val source: MediaSource,
        val durationMillis: Long,
        val waveform: ImmutableList<Int>,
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

    /** A message kind this app version cannot show. */
    @Serializable
    data object Unsupported : MessageBodyUi
}

/** @property aspectRatio width / height, `null` when unknown. */
@Immutable
@Serializable
internal data class ImageUi(val source: MediaSource, val aspectRatio: Float?)
