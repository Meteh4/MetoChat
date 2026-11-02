@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoDisclosureRow
import com.metoly.metochat.core.designsystem.component.MetoGlassToggle
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoIconDisc
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.notification.MuteDuration
import com.metoly.metochat.feature.chat.impl.ui.component.actions.label
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_groups_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_groups_none
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_count_many
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_count_more
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_count_one
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_none
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_thumbnail
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_media_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_notifications_muted
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_notifications_muted_until
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_notifications_muted_until_day
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_notifications_on
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_notifications_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_shared_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_starred_description
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_starred_title
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_many
import com.metoly.metochat.feature.chat.impl.resources.chat_group_member_count_one
import com.metoly.metochat.feature.chat.impl.resources.chat_group_untitled
import com.metoly.metochat.feature.chat.impl.resources.chat_mute_menu_mentions_note
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the two share: the chat's photos and videos (with the newest few under the tile, and the
 * gallery behind it) and the starred messages. Shown once a chat is known.
 */
@Composable
internal fun ContactSharedSection(
    media: ContactMediaUi,
    onOpenMedia: () -> Unit,
    onOpenMediaItem: (ContactMediaThumbUi) -> Unit,
    onOpenStarred: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(stringResource(Res.string.chat_contact_shared_caption))
        MetoDisclosureRow(
            title = stringResource(Res.string.chat_contact_media_title),
            onClick = onOpenMedia,
            icon = MetoIcons.Collections,
            tint = MetoSettingColors.Storage,
            supportingText = when {
                !media.isLoaded -> null
                media.count == 0 -> stringResource(Res.string.chat_contact_media_none)
                media.hasMore -> stringResource(Res.string.chat_contact_media_count_more, media.count)
                media.count == 1 -> stringResource(Res.string.chat_contact_media_count_one)
                else -> stringResource(Res.string.chat_contact_media_count_many, media.count)
            },
        )
        if (media.recent.isNotEmpty()) {
            MetoGlassSurface(modifier = Modifier.fillMaxWidth()) {
                RecentMediaStrip(items = media.recent, onOpen = onOpenMediaItem)
            }
        }
        MetoDisclosureRow(
            title = stringResource(Res.string.chat_contact_starred_title),
            onClick = onOpenStarred,
            icon = MetoIcons.Star,
            tint = MetoSettingColors.Notifications,
            supportingText = stringResource(Res.string.chat_contact_starred_description),
        )
    }
}

/** The newest photos and videos as small rounded tiles; a tap opens the viewer on that one. */
@Composable
private fun RecentMediaStrip(items: ImmutableList<ContactMediaThumbUi>, onOpen: (ContactMediaThumbUi) -> Unit) {
    val description = stringResource(Res.string.chat_contact_media_thumbnail)
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        contentPadding = PaddingValues(MetoSpacing.md),
    ) {
        items(items, key = { it.key }) { item ->
            Box(
                modifier = Modifier
                    .size(ThumbnailSize)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(onClickLabel = description) { onOpen(item) },
            ) {
                item.source?.let { source ->
                    AsyncImage(
                        model = source,
                        contentDescription = description,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (item.isVideo) {
                    Icon(
                        painter = painterResource(MetoIcons.PlayArrow),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.align(Alignment.Center).size(VideoGlyphSize),
                    )
                }
            }
        }
    }
}

/**
 * The notifications of the chat for the signed-in user: the switch is "notifications on";
 * switching them off asks for how long, switching them back on needs no question.
 */
@Composable
internal fun ContactNotificationsTile(
    muteEnd: MuteEndUi?,
    enabled: Boolean,
    onUnmute: () -> Unit,
    onMuteFor: (MuteDuration) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isMuted = muteEnd != null
    var isDurationMenuOpen by remember { mutableStateOf(false) }
    val toggle = { if (isMuted) onUnmute() else isDurationMenuOpen = true }
    val supporting = when (muteEnd) {
        null -> stringResource(Res.string.chat_contact_notifications_on)
        MuteEndUi.Forever -> stringResource(Res.string.chat_contact_notifications_muted)
        is MuteEndUi.Today -> stringResource(Res.string.chat_contact_notifications_muted_until, muteEnd.time)
        is MuteEndUi.OnDay -> stringResource(
            Res.string.chat_contact_notifications_muted_until_day,
            muteEnd.day.asString(),
            muteEnd.time,
        )
    }
    MetoSettingTile(
        title = stringResource(Res.string.chat_contact_notifications_title),
        modifier = modifier,
        onClick = { if (enabled) toggle() },
        icon = if (isMuted) MetoIcons.NotificationsOff else MetoIcons.Notifications,
        tint = MetoSettingColors.Notifications,
        supportingText = supporting,
        enabled = enabled,
        trailing = {
            Box {
                MetoGlassToggle(checked = !isMuted, onCheckedChange = { toggle() }, enabled = enabled)
                ContactMuteDurationMenu(
                    expanded = isDurationMenuOpen,
                    onDismiss = { isDurationMenuOpen = false },
                    onSelect = onMuteFor,
                )
            }
        },
    )
}

/** The same anchored mute duration menu is used by the profile tile and quick action. */
@Composable
internal fun ContactMuteDurationMenu(expanded: Boolean, onDismiss: () -> Unit, onSelect: (MuteDuration) -> Unit) {
    MetoDropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        MuteDuration.entries.forEach { duration ->
            item(duration.label(), onClick = { onSelect(duration) })
        }
        // Muting a chat does not necessarily silence mentions (ADR 0040).
        item(Res.string.chat_mute_menu_mentions_note, enabled = false, onClick = {})
    }
}

/** The groups both are members of, each a tile that opens the group; a quiet line when there are none. */
@Composable
internal fun ContactGroupsSection(
    groups: ImmutableList<CommonGroupUi>,
    onOpenGroup: (conversationId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm)) {
        MetoSectionCaption(
            title = stringResource(Res.string.chat_contact_groups_caption),
            badge = groups.size.takeIf { it > 0 }?.toString(),
        )
        if (groups.isEmpty()) {
            MetoGlassSurface(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(MetoSpacing.md),
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MetoIconDisc(icon = MetoIcons.Groups, tint = MetoSettingColors.Members)
                    Text(
                        text = stringResource(Res.string.chat_contact_groups_none),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        groups.forEach { group ->
            MetoSettingTile(
                title = group.title.ifBlank { stringResource(Res.string.chat_group_untitled) },
                onClick = { onOpenGroup(group.conversationId) },
                supportingText = if (group.memberCount == 1) {
                    stringResource(Res.string.chat_group_member_count_one)
                } else {
                    stringResource(Res.string.chat_group_member_count_many, group.memberCount)
                },
                leading = {
                    MetoAvatar(
                        imageUrl = group.photoInline,
                        contentDescription = null,
                        size = GroupAvatarSize,
                        imageSource = group.photoPath?.takeIf { group.photoInline == null }
                            ?.let(MediaSource::Remote),
                        groupId = group.conversationId,
                        placeholderPainter = painterResource(MetoIcons.Groups),
                    )
                },
            )
        }
    }
}

private val ThumbnailSize = 72.dp
private val VideoGlyphSize = 24.dp
private val GroupAvatarSize = 40.dp
