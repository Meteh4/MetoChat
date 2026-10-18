@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui.storage

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.metoly.metochat.core.designsystem.component.MetoCheckbox
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.ui.time.asString
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.storage_saved_to_device
import com.metoly.metochat.feature.profile.impl.resources.storage_select
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val DiscSize = MetoSpacing.xxl
private val KindIconSize = MetoSpacing.md
private val SavedIconSize = MetoSpacing.lg

/**
 * One file this device holds: what kind it is, the name it keeps, its size and the day it arrived.
 *
 * While the user is choosing files to delete the kind badge gives way to a checkbox; a long press
 * (or a tap outside the selection) starts choosing, and a file that was also saved to the gallery
 * says so, because deleting it here leaves that copy alone.
 */
@Composable
internal fun StorageFileRow(
    file: StoredFileUi,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onToggle: () -> Unit,
    onStartSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(if (isSelected) colors.secondaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = { if (isSelectionMode) onToggle() else onStartSelection() },
                onLongClick = onStartSelection,
                onLongClickLabel = stringResource(Res.string.storage_select),
            )
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        if (isSelectionMode) {
            MetoCheckbox(checked = isSelected, onCheckedChange = { onToggle() })
        } else {
            KindBadge(file.kind)
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MetoSpacing.xxs)) {
            Text(
                text = file.fileName,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                // Keeps the extension visible: "Midnight Jazz…Session.mp3".
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                text = "${file.size} · ${file.downloadedAt.asString()}",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (file.savedToDevice) {
            Icon(
                painter = painterResource(MetoIcons.CheckCircle),
                contentDescription = stringResource(Res.string.storage_saved_to_device),
                tint = colors.primary,
                modifier = Modifier.size(SavedIconSize),
            )
        }
    }
}

/** The kind of file, in the colour the app gives that kind everywhere else. */
@Composable
private fun KindBadge(kind: MediaFileKind) {
    Box(
        modifier = Modifier.size(DiscSize).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(kind.icon()),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(KindIconSize),
        )
    }
}

private fun MediaFileKind.icon() = when (this) {
    MediaFileKind.Image -> MetoIcons.Image
    MediaFileKind.Video -> MetoIcons.Videocam
    MediaFileKind.Audio -> MetoIcons.Audiotrack
    MediaFileKind.Document -> MetoIcons.Description
}
