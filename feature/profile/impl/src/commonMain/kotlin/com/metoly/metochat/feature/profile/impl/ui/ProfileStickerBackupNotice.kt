@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.sticker.StickerBackupDelayReason
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_backing_up
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_delayed_offline
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_delayed_retrying
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_delayed_title
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_sync_now
import com.metoly.metochat.feature.profile.impl.resources.profile_sticker_backup_sync_now_description
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The profile's answer to "where is my sticker backup?" (ADR 0041, finding B-11): the backlog used
 * to be visible only inside a chat's sticker picker, so a user who never opened the picker learned
 * about it at the sign-out dialog, too late to act.
 *
 * The notice follows the picker's card rather than inventing a second language: quiet while the
 * library is safe (nothing is drawn), a spinner while changes are on their way, and — when the
 * backup cannot catch up yet — how many changes are stuck, why, and the one action that helps.
 * It is a polite live region, and its action exists only when a tap can do something, because a
 * button that would be a silent no-op offline teaches the user not to trust the row.
 *
 * @param status what the synchronizer reports; [StickerBackupStatus.UpToDate] draws nothing.
 * @param onSyncNow asks for an attempt now; the synchronizer's growing pause starts over.
 */
@Composable
internal fun StickerBackupNotice(
    status: StickerBackupStatus,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (status) {
        StickerBackupStatus.UpToDate -> Unit
        is StickerBackupStatus.BackingUp -> NoticeCard(modifier = modifier) {
            CircularProgressIndicator(
                modifier = Modifier.size(IndicatorSize),
                strokeWidth = 1.5.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = pluralStringResource(
                    Res.plurals.profile_sticker_backup_backing_up,
                    status.pendingChanges,
                    status.pendingChanges,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        is StickerBackupStatus.Delayed -> DelayedNotice(status = status, onSyncNow = onSyncNow, modifier = modifier)
    }
}

/** One quiet surface for both states, so the notice does not jump between them. */
@Composable
private fun NoticeCard(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = MetoSpacing.md)
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** The backup is behind and cannot catch up yet: the count, the reason, and — if it helps — a tap. */
@Composable
private fun DelayedNotice(
    status: StickerBackupStatus.Delayed,
    onSyncNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val syncNowDescription = stringResource(Res.string.profile_sticker_backup_sync_now_description)
    NoticeCard(modifier = modifier) {
        Icon(
            painter = painterResource(MetoIcons.Schedule),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(IconSize),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
        ) {
            Text(
                text = stringResource(Res.string.profile_sticker_backup_delayed_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = when (status.reason) {
                    StickerBackupDelayReason.Offline -> pluralStringResource(
                        Res.plurals.profile_sticker_backup_delayed_offline,
                        status.pendingChanges,
                        status.pendingChanges,
                    )
                    StickerBackupDelayReason.Retrying -> pluralStringResource(
                        Res.plurals.profile_sticker_backup_delayed_retrying,
                        status.pendingChanges,
                        status.pendingChanges,
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // Without a connection the backup resumes by itself: the row says so instead of offering a
        // tap that the synchronizer would ignore.
        if (status.reason == StickerBackupDelayReason.Retrying) {
            TextButton(
                onClick = onSyncNow,
                modifier = Modifier.semantics { contentDescription = syncNowDescription },
            ) {
                Text(
                    text = stringResource(Res.string.profile_sticker_backup_sync_now),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

private val IndicatorSize = 14.dp
private val IconSize = 16.dp
