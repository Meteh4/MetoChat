@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Badge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoEmptyState
import com.metoly.metochat.core.designsystem.component.MetoEmptyStateDefaults
import com.metoly.metochat.core.designsystem.component.MetoEmptyStateVariant
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSecondaryButton
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.conversation.LastMessagePreview
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.paging.LoadMoreFooter
import com.metoly.metochat.core.ui.paging.LoadMoreNearEnd
import com.metoly.metochat.core.ui.paging.LoadMoreStatus
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.core.ui.tab.OnTabReselected
import com.metoly.metochat.core.ui.user.UserListItem
import com.metoly.metochat.core.ui.user.UserListItemPlaceholder
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_create_group
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_body
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_headline
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_offline_body
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_offline_title
import com.metoly.metochat.feature.groups.impl.resources.groups_empty_title
import com.metoly.metochat.feature.groups.impl.resources.groups_group_untitled
import com.metoly.metochat.feature.groups.impl.resources.groups_manage_group
import com.metoly.metochat.feature.groups.impl.resources.groups_search_empty
import com.metoly.metochat.feature.groups.impl.resources.groups_search_failed
import com.metoly.metochat.feature.groups.impl.resources.groups_search_offline
import com.metoly.metochat.feature.groups.impl.resources.groups_search_retry
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_audio
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_deleted
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_document
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_encrypted
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_group_activity
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_location
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_poll
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_sticker
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_unknown_sender
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_unsupported
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_video
import com.metoly.metochat.feature.groups.impl.resources.groups_preview_voice
import com.metoly.metochat.feature.groups.impl.resources.groups_unread_badge_overflow
import com.metoly.metochat.feature.groups.impl.resources.groups_you
import org.jetbrains.compose.resources.stringResource

private const val PLACEHOLDER_COUNT = 5
private const val CONTENT_TYPE_PLACEHOLDER = "placeholder"
private const val CONTENT_TYPE_GROUP = "group"
private const val CONTENT_TYPE_LOAD_MORE = "load_more"
private const val KEY_LOAD_MORE = "load_more"
private const val SCROLL_TO_TOP_JUMP_INDEX = 10
private val LINE_BREAKS = Regex("\\s*[\\r\\n]+\\s*")

@Composable
internal fun GroupList(
    state: GroupsUiState,
    contentPadding: PaddingValues,
    onOpenChat: (conversationId: String) -> Unit,
    onAction: (GroupsAction) -> Unit,
) {
    if (state.isEmptyMainList) {
        EmptyGroups(
            isOffline = state.isOffline,
            onCreate = { onAction(GroupsAction.CreateClicked) },
            modifier = Modifier.fillMaxSize().padding(contentPadding),
        )
        return
    }
    val listState = rememberLazyListState()
    LaunchedEffect(state.query) { listState.scrollToItem(0) }
    OnTabReselected {
        if (listState.firstVisibleItemIndex > SCROLL_TO_TOP_JUMP_INDEX) listState.scrollToItem(SCROLL_TO_TOP_JUMP_INDEX)
        listState.animateScrollToItem(0)
    }
    LoadMoreNearEnd(
        listState = listState,
        canLoadMore = state.canLoadMore && !state.isLoading,
        status = state.loadMoreStatus,
        onLoadMore = { onAction(GroupsAction.LoadMoreGroups) },
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        if (state.isLoading) {
            items(count = PLACEHOLDER_COUNT, contentType = { CONTENT_TYPE_PLACEHOLDER }) {
                UserListItemPlaceholder(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceBright),
                )
            }
        } else {
            if (state.groups.isEmpty()) {
                item(key = "search_empty") {
                    Column(
                        modifier = Modifier.fillParentMaxWidth().padding(vertical = MetoSpacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(if (state.isSearchFailed) Res.string.groups_search_failed else Res.string.groups_search_empty))
                        if (state.isOffline) Text(stringResource(Res.string.groups_search_offline), style = MaterialTheme.typography.bodySmall)
                        if (state.isSearchFailed) {
                            Spacer(Modifier.height(MetoSpacing.md))
                            MetoSecondaryButton(
                                text = stringResource(Res.string.groups_search_retry),
                                onClick = { onAction(GroupsAction.RetryLoadMoreGroups) },
                                modifier = Modifier.widthIn(max = MetoEmptyStateDefaults.ActionWidth),
                            )
                        }
                    }
                }
            } else if (state.query.isNotBlank() && state.isOffline) {
                item(key = "search_offline") {
                    Text(stringResource(Res.string.groups_search_offline), style = MaterialTheme.typography.bodySmall)
                }
            }
            items(state.groups, key = GroupRowUi::id, contentType = { CONTENT_TYPE_GROUP }) { group ->
                GroupRow(
                    group = group,
                    onClick = { onOpenChat(group.id) },
                    onManage = { onAction(GroupsAction.ManageClicked(group.id)) },
                    modifier = Modifier.animateItem(),
                )
            }
            if (state.loadMoreStatus != LoadMoreStatus.Idle && !state.isSearchFailed) {
                item(key = KEY_LOAD_MORE, contentType = CONTENT_TYPE_LOAD_MORE) {
                    LoadMoreFooter(
                        status = state.loadMoreStatus,
                        onRetry = { onAction(GroupsAction.RetryLoadMoreGroups) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/** The same first-use treatment as Chats; an offline cache miss instead explains uncertainty. */
@Composable
private fun EmptyGroups(isOffline: Boolean, onCreate: () -> Unit, modifier: Modifier = Modifier) {
    if (isOffline) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            MetoEmptyState(
                icon = MetoIcons.Groups,
                title = stringResource(Res.string.groups_empty_offline_title),
                body = stringResource(Res.string.groups_empty_offline_body),
            )
        }
    } else {
        MetoEmptyState(
            icon = MetoIcons.Groups,
            title = stringResource(Res.string.groups_empty_headline),
            body = stringResource(Res.string.groups_empty_body),
            modifier = modifier,
            variant = MetoEmptyStateVariant.Welcome,
            caption = stringResource(Res.string.groups_empty_title),
            action = { MetoPrimaryButton(text = stringResource(Res.string.groups_create_group), onClick = onCreate) },
        )
    }
}

@Composable
private fun GroupRow(
    group: GroupRowUi,
    onClick: () -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val unread = group.unreadCount > 0
    val message = group.lastMessage
    val supportingContent: (@Composable () -> Unit)? = if (message == null) {
        null
    } else {
        {
            val sender = if (group.isLastMessageMine) {
                stringResource(Res.string.groups_you)
            } else {
                group.senderName ?: stringResource(Res.string.groups_preview_unknown_sender)
            }
            val label = groupMessageLabel(message)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            ) {
                if (message.kind != MessageKind.System && !group.isLastMessageMine) {
                    val avatarSize = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.fontSize.toDp() }
                    MetoAvatar(
                        imageUrl = group.senderAvatarUrl,
                        userId = message.senderId.value,
                        contentDescription = null,
                        size = avatarSize,
                    )
                }
                Text(
                    text = if (message.kind == MessageKind.System) label else "$sender: $label",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (unread) FontWeight.SemiBold else null,
                    color = if (unread) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Surface(
        modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        UserListItem(
            nickname = group.title.ifBlank { stringResource(Res.string.groups_group_untitled) },
            fullName = null,
            avatarUrl = null,
            groupId = group.id,
            ambientImageKey = group.photoPath ?: group.photoInline?.hashCode()?.let { "${group.id}/$it" },
            avatar = {
                GroupPhotoAvatar(
                    photoPath = group.photoPath,
                    photoInline = group.photoInline,
                    groupId = group.id,
                    size = MetoSpacing.touchTarget,
                    modifier = Modifier.clickable(
                        onClickLabel = stringResource(Res.string.groups_manage_group),
                        onClick = onManage,
                    ),
                )
            },
            supportingContent = supportingContent,
            trailingContent = {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs)) {
                    group.timestamp?.let { timestamp ->
                        Text(
                            text = timestamp.asString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (unread) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary) {
                            Text(if (group.unreadCount > 99) stringResource(Res.string.groups_unread_badge_overflow) else group.unreadCount.toString())
                        }
                    }
                }
            },
        )
    }
}

/** Never expose system-event JSON, sticker IDs or ciphertext as a message preview. */
@Composable
private fun groupMessageLabel(message: LastMessagePreview): String {
    val text = message.text.replace(LINE_BREAKS, " ").trim()
    if (text.isNotEmpty() && message.kind !in setOf(MessageKind.Audio, MessageKind.Deleted, MessageKind.System, MessageKind.Sticker, MessageKind.Poll, MessageKind.Encrypted)) return text
    return when (message.kind) {
        MessageKind.Text -> if (text.isBlank()) stringResource(Res.string.groups_preview_encrypted) else text
        MessageKind.Image, MessageKind.MultiImage -> stringResource(Res.string.groups_preview_photo)
        MessageKind.Video -> stringResource(Res.string.groups_preview_video)
        MessageKind.Audio -> stringResource(Res.string.groups_preview_voice)
        MessageKind.AudioFile -> message.fileName ?: stringResource(Res.string.groups_preview_audio)
        MessageKind.Document -> message.fileName ?: stringResource(Res.string.groups_preview_document)
        MessageKind.Location -> stringResource(Res.string.groups_preview_location)
        MessageKind.Sticker -> stringResource(Res.string.groups_preview_sticker)
        MessageKind.Poll -> stringResource(Res.string.groups_preview_poll)
        MessageKind.System -> stringResource(Res.string.groups_preview_group_activity)
        MessageKind.Unsupported -> stringResource(Res.string.groups_preview_unsupported)
        MessageKind.Deleted -> stringResource(Res.string.groups_preview_deleted)
        MessageKind.Encrypted -> stringResource(Res.string.groups_preview_encrypted)
    }
}
