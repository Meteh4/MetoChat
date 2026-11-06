@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.starred

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.feature.chat.impl.ui.image.pixels
import com.metoly.metochat.feature.chat.impl.ui.image.rememberThumbnail
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoFilterChip
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.message.MessageLinks
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_group_untitled
import com.metoly.metochat.feature.chat.impl.resources.chat_selection_copy
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_attachment
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_all
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_audio
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_files
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_media
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_other
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_filter_text
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_audio
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_document
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_location
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_poll
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_sticker
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_video
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_kind_voice
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_unstar
import com.metoly.metochat.feature.chat.impl.resources.chat_starred_you
import com.metoly.metochat.feature.chat.impl.ui.component.bubble.LinkPreviewCard
import com.metoly.metochat.feature.chat.impl.ui.component.highlightedSearchSnippet
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val CardBorderWidth = 1.dp
private const val CARD_BORDER_ALPHA = 0.28f
private val HeaderAvatarSize = 28.dp
private val ThumbnailSize = 52.dp
private val ActionIconSize = 18.dp
private val ActionButtonSize = 32.dp
private val KindIconSize = 14.dp

/**
 * Horizontal filter strip for narrowing starred messages by content category.
 */
@Composable
internal fun StarredFilterRow(
    selected: StarredFilter,
    onSelect: (StarredFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filters = StarredFilter.entries
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = MetoSpacing.lg),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
    ) {
        items(items = filters, key = { it.name }) { filter ->
            MetoFilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                icon = filter.icon(),
            ) {
                Text(text = filter.label())
            }
        }
    }
}

/**
 * A themed card for a single starred message: conversation header with avatar and sender, media
 * preview or category badge, highlighted message text, and quick copy/unstar actions.
 */
@Composable
internal fun StarredMessageCard(
    item: StarredMessageUi,
    query: String,
    onClick: () -> Unit,
    onUnstar: () -> Unit,
    onCopy: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = rememberMetoHaptics()
    val timestamp = if (item.time.isNotEmpty()) "${item.day.asString()} · ${item.time}" else formatSentAt(item.sentAt)
    val fallbackKindLabel = item.kind.label()
    val bodyText = item.text ?: fallbackKindLabel

    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerLow,
        border = BorderStroke(CardBorderWidth, colors.outlineVariant.copy(alpha = CARD_BORDER_ALPHA)),
    ) {
        Column(
            modifier = Modifier.padding(
                start = MetoSpacing.md,
                end = MetoSpacing.sm,
                top = MetoSpacing.sm,
                bottom = MetoSpacing.md,
            ),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
        ) {
            StarredCardHeader(
                item = item,
                timestamp = timestamp,
                onCopy = item.text?.takeIf { it.isNotBlank() && onCopy != null }?.let { text -> { onCopy?.invoke(text) } },
                onUnstar = {
                    haptics.toggled(false)
                    onUnstar()
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = MetoSpacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                item.thumbnailSource?.let { source ->
                    StarredThumbnail(source = source, isVideo = item.kind == StarredMessageKind.Video)
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                ) {
                    if (item.kind != StarredMessageKind.Text) {
                        StarredKindPill(kind = item.kind, detail = item.detail)
                    }
                    Text(
                        text = highlightedSearchSnippet(text = bodyText, query = query),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    item.linkPreview?.let { preview ->
                        val uriHandler = LocalUriHandler.current
                        LinkPreviewCard(
                            preview = preview,
                            enabled = true,
                            onOpen = { rawUrl ->
                                MessageLinks.sanitizeOpenableUrl(rawUrl)?.let { safeUrl ->
                                    runCatching { uriHandler.openUri(safeUrl) }
                                }
                            },
                            modifier = Modifier.padding(top = MetoSpacing.xxs),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StarredCardHeader(
    item: StarredMessageUi,
    timestamp: String,
    onCopy: (() -> Unit)?,
    onUnstar: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val youLabel = stringResource(Res.string.chat_starred_you)
    val titleText = when {
        item.isGroup && item.conversationTitle.isNullOrBlank() -> stringResource(Res.string.chat_group_untitled)
        !item.conversationTitle.isNullOrBlank() -> item.conversationTitle
        item.isOwnMessage -> youLabel
        else -> stringResource(Res.string.chat_starred_attachment)
    }
    val subtitleAuthor = when {
        item.isOwnMessage && !item.conversationTitle.isNullOrBlank() -> youLabel
        item.isGroup && !item.senderName.isNullOrBlank() -> item.senderName
        else -> null
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (item.isGroup) {
            MetoAvatar(
                imageUrl = null,
                contentDescription = null,
                size = HeaderAvatarSize,
                imageSource = item.groupPhotoPath?.let(MediaSource::Remote),
                groupId = item.conversationId,
                placeholderPainter = painterResource(MetoIcons.Groups),
            )
        } else {
            MetoAvatar(
                imageUrl = item.conversationAvatarUrl,
                contentDescription = null,
                size = HeaderAvatarSize,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                Text(
                    text = titleText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (subtitleAuthor != null) {
                    Text(
                        text = "· $subtitleAuthor",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
        if (onCopy != null) {
            IconButton(onClick = onCopy, modifier = Modifier.size(ActionButtonSize)) {
                Icon(
                    painter = painterResource(MetoIcons.ContentCopy),
                    contentDescription = stringResource(Res.string.chat_selection_copy),
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(ActionIconSize),
                )
            }
        }
        IconButton(onClick = onUnstar, modifier = Modifier.size(ActionButtonSize)) {
            Icon(
                painter = painterResource(MetoIcons.Star),
                contentDescription = stringResource(Res.string.chat_starred_unstar),
                tint = colors.primary,
                modifier = Modifier.size(ActionIconSize),
            )
        }
    }
}

@Composable
private fun StarredThumbnail(source: MediaSource, isVideo: Boolean) {
    Box(
        modifier = Modifier
            .size(ThumbnailSize)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        AsyncImage(
            // A 52 dp square, decoded at that and not at the file's own size (R-IMG-4).
            model = rememberThumbnail(source, ThumbnailSize.pixels(), ThumbnailSize.pixels()),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (isVideo) {
            Icon(
                painter = painterResource(MetoIcons.PlayArrow),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(MetoSpacing.lg),
            )
        }
    }
}

@Composable
private fun StarredKindPill(kind: StarredMessageKind, detail: String?) {
    val colors = MaterialTheme.colorScheme
    val label = kind.label()
    val text = if (!detail.isNullOrBlank()) "$label · $detail" else label
    Surface(
        shape = CircleShape,
        color = colors.secondaryContainer,
        contentColor = colors.onSecondaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.sm, vertical = MetoSpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            Icon(
                painter = painterResource(kind.icon()),
                contentDescription = null,
                modifier = Modifier.size(KindIconSize),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun StarredFilter.label(): String = when (this) {
    StarredFilter.All -> stringResource(Res.string.chat_starred_filter_all)
    StarredFilter.Text -> stringResource(Res.string.chat_starred_filter_text)
    StarredFilter.Media -> stringResource(Res.string.chat_starred_filter_media)
    StarredFilter.Audio -> stringResource(Res.string.chat_starred_filter_audio)
    StarredFilter.Files -> stringResource(Res.string.chat_starred_filter_files)
    StarredFilter.Other -> stringResource(Res.string.chat_starred_filter_other)
}

private fun StarredFilter.icon(): DrawableResource = when (this) {
    StarredFilter.All -> MetoIcons.Star
    StarredFilter.Text -> MetoIcons.ChatBubble
    StarredFilter.Media -> MetoIcons.Image
    StarredFilter.Audio -> MetoIcons.Mic
    StarredFilter.Files -> MetoIcons.Description
    StarredFilter.Other -> MetoIcons.Poll
}

@Composable
private fun StarredMessageKind.label(): String = when (this) {
    StarredMessageKind.Text -> stringResource(Res.string.chat_starred_attachment)
    StarredMessageKind.Photo -> stringResource(Res.string.chat_starred_kind_photo)
    StarredMessageKind.Video -> stringResource(Res.string.chat_starred_kind_video)
    StarredMessageKind.Voice -> stringResource(Res.string.chat_starred_kind_voice)
    StarredMessageKind.Audio -> stringResource(Res.string.chat_starred_kind_audio)
    StarredMessageKind.Document -> stringResource(Res.string.chat_starred_kind_document)
    StarredMessageKind.Location -> stringResource(Res.string.chat_starred_kind_location)
    StarredMessageKind.Poll -> stringResource(Res.string.chat_starred_kind_poll)
    StarredMessageKind.Sticker -> stringResource(Res.string.chat_starred_kind_sticker)
}

private fun StarredMessageKind.icon(): DrawableResource = when (this) {
    StarredMessageKind.Text -> MetoIcons.ChatBubble
    StarredMessageKind.Photo -> MetoIcons.Image
    StarredMessageKind.Video -> MetoIcons.Videocam
    StarredMessageKind.Voice -> MetoIcons.Mic
    StarredMessageKind.Audio -> MetoIcons.Audiotrack
    StarredMessageKind.Document -> MetoIcons.Description
    StarredMessageKind.Location -> MetoIcons.LocationOn
    StarredMessageKind.Poll -> MetoIcons.Poll
    StarredMessageKind.Sticker -> MetoIcons.Mood
}
