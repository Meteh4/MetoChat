@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.chat.impl.ui.image.pixels
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoLoadingIndicator
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_search_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_search_empty_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_search_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_search_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_search_hint_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_search_local_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_search_local_caption_limited
import com.metoly.metochat.feature.chat.impl.resources.chat_search_local_empty_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_search_local_hint_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_search_no_text
import com.metoly.metochat.feature.chat.impl.resources.chat_search_offline
import com.metoly.metochat.feature.chat.impl.resources.chat_search_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_audio
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_document
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_location
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_video
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_you
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchResultKind
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchResultUi
import com.metoly.metochat.feature.chat.impl.ui.ChatSearchUi
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val CardBorderWidth = 1.dp
private const val CARD_BORDER_ALPHA = 0.28f
private const val HIGHLIGHT_BG_ALPHA = 0.55f
private val SenderAvatarSize = 22.dp
private val ThumbnailSize = 48.dp
private val KindIconSize = 14.dp
private val ChevronIconSize = 16.dp
private const val SNIPPET_CONTEXT_BEFORE = 36

/**
 * The matches of the chat search, newest first, in place of the messages: themed cards showing the
 * matched snippet with highlighted terms, media badges/thumbnails, and who wrote it, when. Tapping
 * one opens and highlights it in the chat timeline. An encrypted chat's device search carries a
 * quiet scope caption so loaded-only results are not mistaken for the whole server history.
 */
@Composable
internal fun ChatSearchResults(
    state: ChatSearchUi,
    listState: LazyListState,
    onOpenResult: (messageId: String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    topInset: () -> Dp = { 0.dp },
) {
    val contentPadding = remember(topInset) { SearchListPadding(topInset) }
    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            if (state.isLocal) {
                item(key = "search_local_scope", contentType = "search_scope") {
                    MetoSectionCaption(
                        title = stringResource(
                            if (state.localHistoryLimited) {
                                Res.string.chat_search_local_caption_limited
                            } else {
                                Res.string.chat_search_local_caption
                            },
                        ),
                    )
                }
            }
            items(items = state.results, key = { it.messageId }, contentType = { "search_result" }) { result ->
                ChatSearchResultCard(
                    result = result,
                    query = state.query,
                    onClick = { onOpenResult(result.messageId) },
                    modifier = Modifier.animateItem(),
                )
            }
            if (state.results.isNotEmpty()) {
                item(key = "search_load_more", contentType = "load_more") {
                    LoadMoreFooter(status = state.loadMoreStatus, onRetry = onRetry)
                }
            }
        }
        if (state.results.isEmpty()) {
            SearchPlaceholder(
                query = state.query,
                isSearching = state.isSearching,
                isLoaded = state.isLoaded,
                isLocal = state.isLocal,
                localHistoryLimited = state.localHistoryLimited,
                failure = state.failure,
                onRetry = onRetry,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    if (state.results.isNotEmpty()) {
        LoadMoreNearEnd(
            listState = listState,
            canLoadMore = state.hasMore,
            status = state.loadMoreStatus,
            onLoadMore = onLoadMore,
        )
    }
}

@Composable
private fun ChatSearchResultCard(
    result: ChatSearchResultUi,
    query: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val day = result.day.asString()
    val authorLabel = when {
        result.isOwnMessage -> stringResource(Res.string.chat_starred_you)
        result.senderName != null -> result.senderName
        else -> null
    }
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow,
        border = BorderStroke(CardBorderWidth, colors.outlineVariant.copy(alpha = CARD_BORDER_ALPHA)),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                if (result.senderAvatarUrl != null) {
                    MetoAvatar(imageUrl = result.senderAvatarUrl, contentDescription = null, size = SenderAvatarSize)
                }
                if (authorLabel != null) {
                    Text(
                        text = authorLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (result.isOwnMessage) colors.onSurfaceVariant else colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (result.kind != ChatSearchResultKind.Text) {
                    SearchResultKindPill(kind = result.kind, detail = result.detail)
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = "$day · ${result.time}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
                Icon(
                    painter = painterResource(MetoIcons.ChevronRight),
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(ChevronIconSize),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                result.thumbnailSource?.let { source ->
                    Box(
                        modifier = Modifier
                            .size(ThumbnailSize)
                            .clip(MaterialTheme.shapes.medium)
                            .background(colors.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = rememberThumbnail(source, ThumbnailSize.pixels(), ThumbnailSize.pixels()),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (result.kind == ChatSearchResultKind.Video) {
                            Icon(
                                painter = painterResource(MetoIcons.PlayArrow),
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(MetoSpacing.lg),
                            )
                        }
                    }
                }
                Text(
                    text = highlightedSearchSnippet(
                        text = result.text ?: result.detail ?: stringResource(Res.string.chat_search_no_text),
                        query = query,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SearchResultKindPill(kind: ChatSearchResultKind, detail: String?) {
    val colors = MaterialTheme.colorScheme
    val (icon, label) = when (kind) {
        ChatSearchResultKind.Photo -> MetoIcons.Image to stringResource(Res.string.chat_starred_kind_photo)
        ChatSearchResultKind.Video -> MetoIcons.Videocam to stringResource(Res.string.chat_starred_kind_video)
        ChatSearchResultKind.Audio -> MetoIcons.Audiotrack to stringResource(Res.string.chat_starred_kind_audio)
        ChatSearchResultKind.Document -> MetoIcons.Description to stringResource(Res.string.chat_starred_kind_document)
        ChatSearchResultKind.Location -> MetoIcons.LocationOn to stringResource(Res.string.chat_starred_kind_location)
        ChatSearchResultKind.Poll -> MetoIcons.Poll to stringResource(Res.string.chat_starred_kind_poll)
        ChatSearchResultKind.Text -> return
    }
    Surface(
        shape = CircleShape,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            Icon(painter = painterResource(icon), contentDescription = null, modifier = Modifier.size(KindIconSize))
            Text(
                text = detail ?: label,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** What the results area shows while there is nothing to list. */
@Composable
private fun SearchPlaceholder(
    query: String,
    isSearching: Boolean,
    isLoaded: Boolean,
    isLocal: Boolean,
    localHistoryLimited: Boolean,
    failure: MessageError?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.padding(horizontal = MetoSpacing.xl), contentAlignment = Alignment.Center) {
        when {
            query.isEmpty() -> SearchHeroState(
                icon = MetoIcons.Search,
                title = stringResource(Res.string.chat_search_hint),
                subtitle = stringResource(
                    if (isLocal) Res.string.chat_search_local_hint_subtitle else Res.string.chat_search_hint_subtitle,
                ),
            )
            isSearching || !isLoaded -> MetoLoadingIndicator()
            failure != null -> SearchHeroState(
                icon = MetoIcons.Error,
                title = stringResource(
                    if (failure == MessageError.Network) Res.string.chat_search_offline else Res.string.chat_search_failed,
                ),
                actionLabel = stringResource(Res.string.chat_search_retry),
                onAction = onRetry,
            )
            else -> SearchHeroState(
                icon = MetoIcons.Search,
                title = stringResource(Res.string.chat_search_empty),
                subtitle = stringResource(
                    if (isLocal && localHistoryLimited) {
                        Res.string.chat_search_local_empty_subtitle
                    } else {
                        Res.string.chat_search_empty_subtitle
                    },
                ),
            )
        }
    }
}

@Composable
private fun SearchHeroState(
    icon: DrawableResource,
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterVertically),
    ) {
        Surface(shape = CircleShape, color = colors.secondaryContainer) {
            Box(modifier = Modifier.size(MetoSpacing.xxxl), contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colors.onSecondaryContainer,
                    modifier = Modifier.size(MetoSpacing.xl),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = colors.onSurface,
            textAlign = TextAlign.Center,
        )
        if (subtitle != null) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (actionLabel != null && onAction != null) {
            MetoSecondaryButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier.padding(top = MetoSpacing.xs),
            )
        }
    }
}

/**
 * [text] windowed around the first match and with every occurrence of [query] highlighted so a
 * match inside a long message is always visible in the two-line preview.
 */
@Composable
internal fun highlightedSearchSnippet(text: String, query: String): AnnotatedString {
    val colors = MaterialTheme.colorScheme
    val highlightColor = colors.primary
    val highlightBg = colors.primaryContainer.copy(alpha = HIGHLIGHT_BG_ALPHA)
    return remember(text, query, highlightColor, highlightBg) {
        if (query.isEmpty()) return@remember AnnotatedString(text)
        val firstMatch = text.indexOf(query, ignoreCase = true)
        val windowed = if (firstMatch > SNIPPET_CONTEXT_BEFORE) {
            val start = text.lastIndexOf(' ', startIndex = firstMatch - SNIPPET_CONTEXT_BEFORE)
                .takeIf { it > 0 } ?: (firstMatch - SNIPPET_CONTEXT_BEFORE)
            "…" + text.substring(start).trimStart()
        } else {
            text
        }
        val style = SpanStyle(
            color = highlightColor,
            background = highlightBg,
            fontWeight = FontWeight.SemiBold,
        )
        buildAnnotatedString {
            var index = 0
            while (index < windowed.length) {
                val match = windowed.indexOf(query, startIndex = index, ignoreCase = true)
                if (match < 0) {
                    append(windowed, index, windowed.length)
                    break
                }
                append(windowed, index, match)
                withStyle(style) { append(windowed, match, match + query.length) }
                index = match + query.length
            }
        }
    }
}

@Stable
@Suppress("unused") // PaddingValues contract requires layoutDirection.
private class SearchListPadding(private val topInset: () -> Dp) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateTopPadding(): Dp = MetoSpacing.sm + topInset()
    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = MetoSpacing.lg
    override fun calculateBottomPadding(): Dp = MetoSpacing.xl
}
