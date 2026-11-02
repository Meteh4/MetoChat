@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.forward

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.conversation.ConversationError
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers

/**
 * One chat the message can be forwarded into (ADR 0005 §8). It carries data, never wording: the
 * row words an untitled group and a member count from resources (R-LANG-3).
 *
 * @property conversationId the chat a tap forwards into.
 * @property title the name the app shows for the chat: a peer's display name, else their handle;
 *   a group's own title, empty while it has none.
 * @property handle "@username" of a direct chat's peer, the row's second line; `null` for a group,
 *   whose second line is its member count.
 * @property memberCount the group's members, the signed-in user among them; `0` for a direct chat.
 * @property avatarUrl the peer's avatar; `null` for a group, whose photo is [photoPath].
 * @property photoPath the private Storage path of the group's photo; `null` for a direct chat and
 *   for a group without a photo, which then wears the groups glyph.
 * @property isGroup a group chat: it wears the group photo (or the glyph) and its member count.
 * @property isArchived a chat the user archived, which a term finds although the list under the
 *   search box does not hold it: the row says so (ADR 0033).
 */
@Immutable
@Serializable
internal data class ForwardTargetUi(
    val conversationId: String,
    val title: String,
    val handle: String? = null,
    val memberCount: Int = 0,
    val avatarUrl: String? = null,
    val photoPath: String? = null,
    @Transient val photoInline: String? = null,
    val isGroup: Boolean = false,
    val isArchived: Boolean = false,
)

/**
 * The forward picker's state.
 *
 * @property isLoading true until the list is known (stored or answered); afterward the last list
 *   stays visible while it is refreshed in the background.
 * @property targets the chats to pick from, already narrowed to what the search settled on.
 * @property query the term the typing settled on (R-PERF-10); the keystrokes live in the screen's
 *   `TextFieldState`.
 * @property canLoadMore more chats can be listed: the next stored page, or the next page of the
 *   matches of the term while the server answers it.
 * @property loadMoreStatus the state of that next page ([LoadMoreStatus]).
 * @property isSearchFailed the server could not answer the term (R-PAGE-8): the sheet offers the
 *   retry instead of wearing the empty result a real "nothing matches" wears.
 * @property isOffline the device has no connection: stored chats are listed and the search is
 *   matched on the device (§8.8). A forward that carries a file waits in the outbox like any send;
 *   one the server copies needs a connection and says so (R-OFF-5, R-OFF-10).
 * @property forwardingTargetId the chat a tap is being forwarded into; `null` while none is.
 */
@Immutable
@Serializable
internal data class ForwardUiState(
    val isLoading: Boolean = true,
    val targets: ImmutableList<ForwardTargetUi> = persistentListOf(),
    val query: String = "",
    val canLoadMore: Boolean = false,
    val loadMoreStatus: LoadMoreStatus = LoadMoreStatus.Idle,
    val isSearchFailed: Boolean = false,
    val isOffline: Boolean = false,
    val forwardingTargetId: String? = null,
) {
    /** A tap is being forwarded: another one is ignored until the sheet closes or the tap fails. */
    val isForwarding: Boolean get() = forwardingTargetId != null
}

@Serializable
internal sealed interface ForwardAction {

    /** The search box settled on this query (`MetoUserSearch.DEBOUNCE_MILLIS` after the last edit). */
    @Serializable
    data class QueryChanged(val query: String) : ForwardAction

    /**
     * The user tapped the chat [conversationId], which the row named [title]: the message is
     * forwarded at once, and the confirmation the sheet posts names that chat.
     */
    @Serializable
    data class SelectTarget(val conversationId: String, val title: String) : ForwardAction

    /** The list reached its end: the next page of chats, or of the matches of the term. */
    @Serializable
    data object LoadMore : ForwardAction

    /** Asks again for the page that failed. */
    @Serializable
    data object RetryLoadMore : ForwardAction
}

@Serializable
internal sealed interface ForwardEffect {

    /**
     * The message reached the chat [conversationId], which the row named [targetTitle]: the sheet
     * closes, and the confirmation is posted to the app-wide toaster, which outlives it and offers
     * the way there (ADR 0033 leaves no dead end).
     */
    @Serializable
    data class Forwarded(val conversationId: String, val targetTitle: String) : ForwardEffect

    /** The forward itself was refused: the message is gone, the target blocks it, the network did. */
    @Serializable
    data class ShowMessageError(val error: MessageError) : ForwardEffect

    /** The chats, or the matches of the term, could not be read. */
    @Serializable
    data class ShowListError(val error: ConversationError) : ForwardEffect
}
