package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.runtime.Immutable
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * A starred message in the list. [text] is `null` for attachments, which the screen labels
 * itself so the text stays translatable.
 */
@Immutable
internal data class StarredMessageUi(
    val messageId: String,
    val conversationId: String,
    val text: String?,
    val sentAt: Instant,
)

@Immutable
internal data class StarredMessagesUi(
    val items: ImmutableList<StarredMessageUi> = persistentListOf(),
    val isLoading: Boolean = true,
    val canLoadMore: Boolean = true,
    val hasFailed: Boolean = false,
)

internal sealed interface StarredMessagesAction {
    /** The user reached the end of the list. */
    data object LoadMore : StarredMessagesAction

    /** Retries the page that failed, or the first page when nothing loaded yet. */
    data object Retry : StarredMessagesAction
}
