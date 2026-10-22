@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_backing_up
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_delayed_offline
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_delayed_retrying
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_delayed_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_retry
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_retry_description
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The picker's one honest line about the private backup (ADR 0012, ADR 0041).
 *
 * It stays out of the way while the library is safe: the caller draws nothing when every local
 * change has reached the account. A change on its way is a quiet card with a small spinner; a
 * change that cannot go out yet says how many exist only on this device, why, and offers the one
 * useful action. The card is a polite live region, so a screen reader hears the state change
 * rather than discovering it later, and it grows between states instead of jumping.
 *
 * @param status what the synchronizer reports. Callers hide it for
 *   [StickerBackupStatus.UpToDate]; the branch here keeps that state harmless if not.
 * @param onRetry asks for an attempt now; the synchronizer's growing retry pause starts over.
 */
@Composable
internal fun StickerBackupStatusRow(
    status: StickerBackupStatus,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val card = stickerBackupCardStateOf(status)) {
        StickerBackupCardState.Hidden -> Unit
        is StickerBackupCardState.Progress -> BackupCard(modifier = modifier) {
            CircularProgressIndicator(
                modifier = Modifier.size(IndicatorSize),
                strokeWidth = 1.5.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = pluralStringResource(
                    Res.plurals.chat_sticker_backup_backing_up,
                    card.pendingChanges,
                    card.pendingChanges,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        is StickerBackupCardState.Delayed -> DelayedBackupCard(card = card, onRetry = onRetry, modifier = modifier)
    }
}

/** The quiet state: one line, no action, no alarm. */
@Composable
private fun BackupCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
            content = { content() },
        )
    }
}

/**
 * The backup is behind and cannot catch up yet: the count, the reason, and a retry. The card is
 * quiet like the chat's archive and connection notices — a delay is a notice, not an error the
 * user caused.
 */
@Composable
private fun DelayedBackupCard(
    card: StickerBackupCardState.Delayed,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val retryDescription = stringResource(Res.string.chat_sticker_backup_retry_description)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(MaterialTheme.motionScheme.defaultSpatialSpec())
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(start = MetoSpacing.md, end = MetoSpacing.xs, top = MetoSpacing.sm, bottom = MetoSpacing.sm),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Schedule),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(BannerIconSize),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs),
            ) {
                Text(
                    text = stringResource(Res.string.chat_sticker_backup_delayed_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = when (card.reason) {
                        StickerBackupDelayReason.Offline -> pluralStringResource(
                            Res.plurals.chat_sticker_backup_delayed_offline,
                            card.pendingChanges,
                            card.pendingChanges,
                        )
                        StickerBackupDelayReason.Retrying -> pluralStringResource(
                            Res.plurals.chat_sticker_backup_delayed_retrying,
                            card.pendingChanges,
                            card.pendingChanges,
                        )
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Only a failed attempt can be helped by a tap; while there is no connection the
            // backup resumes by itself, so the card offers no button that would do nothing.
            if (card.canRetry) {
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier.semantics { contentDescription = retryDescription },
                ) {
                    Text(
                        text = stringResource(Res.string.chat_sticker_backup_retry),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

private val IndicatorSize = 12.dp
private val BannerIconSize = 16.dp
