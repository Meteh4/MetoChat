@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.DateLabel
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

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
 * The independent conversation search destination and its results.
 *
 * @property query the term the results belong to; it follows the box after the typing pause
 *   (R-PERF-10).
 * @property results the matches returned for [query], newest first (server for plaintext chats,
 *   native protected history for MLS, opened timeline for other encrypted chats).
 * @property isLocal the search runs on this device because the chat is end-to-end encrypted; the
 *   query is not sent to the server (ADR 0054).
 * @property localHistoryLimited non-MLS encrypted search covers only the opened chat window;
 *   MLS can scan older native-authenticated pages locally without loading them into the timeline.
 * @property isSearching a page of results is on its way.
 * @property isLoaded a page arrived (or its request failed): until then the results are not known
 *   and the bar shows a spinner instead of "no results".
 * @property hasMore more results may exist on the server or in the next protected MLS scan window.
 * @property loadMoreStatus the "next page of results" state: a spinner or a retry under the list.
 * @property failure why the last page failed, `null` when it did not.
 */
@Immutable
@Serializable
internal data class ChatSearchUi(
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

/** Debounced search commands; raw keystrokes stay in TextFieldState. */
internal sealed interface ChatSearchAction {
    data class QueryChanged(val query: String) : ChatSearchAction
    data object LoadMore : ChatSearchAction
    data object Retry : ChatSearchAction
}
