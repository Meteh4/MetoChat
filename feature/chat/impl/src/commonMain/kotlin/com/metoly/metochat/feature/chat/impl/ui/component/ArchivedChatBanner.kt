@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_archived_banner
import com.metoly.metochat.feature.chat.impl.resources.chat_archived_banner_action
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * Says that this chat is in the user's Archive, with the one tap that brings it back (ADR 0033).
 *
 * Archiving is durable: a message arriving does not undo it, so a user who lands in an archived
 * chat — from a notification, from a friend's profile, from the Archive itself — would otherwise
 * have no way of knowing why the chat is missing from their list. The bar is the same quiet shape
 * as the offline one above it, and slides in and out with the state.
 */
@Composable
internal fun ArchivedChatBanner(isArchived: Boolean, onUnarchive: () -> Unit, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = isArchived,
        modifier = modifier,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = MetoSpacing.lg, end = MetoSpacing.sm, top = MetoSpacing.xs, bottom = MetoSpacing.xs)
                .semantics { liveRegion = LiveRegionMode.Polite },
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Archive),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(BannerIconSize),
            )
            Text(
                text = stringResource(Res.string.chat_archived_banner),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            // The action keeps the family's touch target without making the bar taller than a line.
            TextButton(onClick = onUnarchive) {
                Text(
                    text = stringResource(Res.string.chat_archived_banner_action),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private val BannerIconSize = 16.dp
