@file:Suppress("RedundantSuppression", "SpellCheckingInspection")
@file:UseSerializers(ImmutableListSerializer::class)

package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.common.serialization.ImmutableListSerializer
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.time.DateLabel
import com.metoly.metochat.feature.chat.impl.ui.model.LinkPreviewUi
import kotlin.time.Instant
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.UseSerializers

/** The content category of a starred message. */
@Serializable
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
@Serializable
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
@Serializable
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
    @Transient val groupPhotoInline: String? = null,
    val isGroup: Boolean = false,
    val senderName: String? = null,
    val isOwnMessage: Boolean = false,
    val day: DateLabel = DateLabel.Today,
    val time: String = "",
    val linkPreview: LinkPreviewUi? = null,
)

@Immutable
@Serializable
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

@Serializable
internal sealed interface StarredMessagesAction {
    /** The user reached the end of the list. */
    @Serializable
    data object LoadMore : StarredMessagesAction

    /** Retries the page that failed, or the first page when nothing loaded yet. */
    @Serializable
    data object Retry : StarredMessagesAction

    /** Opens or closes the in-screen search bar. */
    @Serializable
    data object ToggleSearch : StarredMessagesAction

    /** Updates the in-screen search query. */
    @Serializable
    data class QueryChanged(val query: String) : StarredMessagesAction

    /** Selects a category filter chip. */
    @Serializable
    data class FilterSelected(val filter: StarredFilter) : StarredMessagesAction

    /** Clears both the search query and category filter. */
    @Serializable
    data object ClearFilters : StarredMessagesAction

    /** Jumps to this starred message inside its conversation. */
    @Serializable
    data class OpenMessage(val conversationId: String, val messageId: String) : StarredMessagesAction

    /** Removes the star from this message. */
    @Serializable
    data class Unstar(val messageId: String) : StarredMessagesAction
}

@Serializable
internal sealed interface StarredMessagesEffect {
    @Serializable
    data class OpenConversation(val conversationId: String) : StarredMessagesEffect

    @Serializable
    data object MessageUnstarred : StarredMessagesEffect
}
