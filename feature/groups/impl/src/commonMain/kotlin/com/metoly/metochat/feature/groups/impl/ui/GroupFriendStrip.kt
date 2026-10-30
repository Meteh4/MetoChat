@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.avatar.MetoAvatar
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_selected_remove
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The width of one chip; wide enough for a short first name under the avatar. */
private val ChipWidth = 64.dp

/** The badge in the avatar's corner that takes the friend out again. */
private val RemoveBadgeSize = 20.dp

/**
 * The friends picked so far, as a row of avatars above the list that is being picked from. It
 * exists so a choice stays visible (and undoable) while the list below shows search results or
 * another page; each chip is a button that removes its friend. The row grows in when the first
 * friend is picked and folds away after the last one is removed, taking its own top spacing with
 * it. Place it in a plain `Column` right under the part it belongs to, not as one more child
 * of a `spacedBy` column, which would keep a gap for the empty strip.
 */
@Composable
internal fun SelectedFriendsStrip(
    friends: ImmutableList<GroupFriendUi>,
    enabled: Boolean,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = friends.isNotEmpty(),
        modifier = modifier,
        enter = expandVertically(motion.defaultSpatialSpec()) + fadeIn(motion.defaultEffectsSpec()),
        exit = shrinkVertically(motion.defaultSpatialSpec()) + fadeOut(motion.defaultEffectsSpec()),
    ) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
            contentPadding = PaddingValues(top = MetoSpacing.sm, bottom = MetoSpacing.xs),
        ) {
            items(items = friends, key = GroupFriendUi::id) { friend ->
                SelectedFriendChip(
                    friend = friend,
                    enabled = enabled,
                    onRemove = { onRemove(friend.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
}

@Composable
private fun SelectedFriendChip(
    friend: GroupFriendUi,
    enabled: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    val removeLabel = stringResource(Res.string.groups_selected_remove, friend.title)
    Column(
        modifier = modifier
            .width(ChipWidth)
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = enabled, onClickLabel = removeLabel, role = Role.Button) {
                haptics.toggled(false)
                onRemove()
            }
            .padding(vertical = MetoSpacing.xxs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
    ) {
        Box {
            MetoAvatar(imageUrl = friend.avatarUrl, contentDescription = null, size = MetoSpacing.touchTarget, userId = friend.id)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(RemoveBadgeSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(MetoIcons.Close),
                    contentDescription = null,
                    modifier = Modifier.size(MetoSpacing.md),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            // The first name is enough under a 48dp avatar; the full name is on the tile and the label.
            text = friend.title.substringBefore(' '),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
