package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.time.DateLabel
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** The content category of a starred message. */
internal enum class StarredMessageKind {
    Text,
    Photo,
    Video,
    Voice,
    Audio,
    Document,
    Location,
    Poll,
    Sticker,
}

/** Filter chips shown above the starred messages list. */
internal enum class StarredFilter {
    All,
    Text,
    Media,
    Audio,
    Files,
    Other,
}

/**
 * A starred message in the list, enriched with its conversation header, sender, formatted
 * timestamp, media preview, and content kind.
 */
@Immutable
internal data class StarredMessageUi(
    val messageId: String,
    val conversationId: String,
    val text: String?,
    val sentAt: Instant,
    val kind: StarredMessageKind = StarredMessageKind.Text,
    val detail: String? = null,
    val thumbnailSource: MediaSource? = null,
    val conversationTitle: String? = null,
    val conversationAvatarUrl: String? = null,
    val groupPhotoPath: String? = null,
    val isGroup: Boolean = false,
    val senderName: String? = null,
    val isOwnMessage: Boolean = false,
    val day: DateLabel = DateLabel.Today,
    val time: String = "",
)

@Immutable
internal data class StarredMessagesUi(
    val items: ImmutableList<StarredMessageUi> = persistentListOf(),
    val totalCount: Int = items.size,
    val query: String = "",
    val isSearchOpen: Boolean = false,
    val filter: StarredFilter = StarredFilter.All,
    val isLoading: Boolean = true,
    val canLoadMore: Boolean = true,
    val hasFailed: Boolean = false,
) {
    val hasActiveFilter: Boolean
        get() = query.isNotBlank() || filter != StarredFilter.All
}

internal sealed interface StarredMessagesAction {
    /** The user reached the end of the list. */
    data object LoadMore : StarredMessagesAction

    /** Retries the page that failed, or the first page when nothing loaded yet. */
    data object Retry : StarredMessagesAction

    /** Opens or closes the in-screen search bar. */
    data object ToggleSearch : StarredMessagesAction

    /** Updates the in-screen search query. */
    data class QueryChanged(val query: String) : StarredMessagesAction

    /** Selects a category filter chip. */
    data class FilterSelected(val filter: StarredFilter) : StarredMessagesAction

    /** Clears both the search query and category filter. */
    data object ClearFilters : StarredMessagesAction

    /** Jumps to this starred message inside its conversation. */
    data class OpenMessage(val conversationId: String, val messageId: String) : StarredMessagesAction

    /** Removes the star from this message. */
    data class Unstar(val conversationId: String, val messageId: String) : StarredMessagesAction
}

internal sealed interface StarredMessagesEffect {
    data class OpenConversation(val conversationId: String) : StarredMessagesEffect
    data object MessageUnstarred : StarredMessagesEffect
}
