package com.metoly.metochat.feature.chat.impl.ui.model

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.serialization.Serializable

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
 * @property isFirstInGroup oldest bubble of a run of messages from the same sender.
 * @property isLastInGroup newest bubble of such a run (gets the bubble "tail").
 */
@Immutable
@Serializable
internal data class MessageItemUi(
    override val key: String,
    val clientId: String,
    val text: String,
    val time: String,
    val isMine: Boolean,
    val status: MessageStatusUi?,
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
