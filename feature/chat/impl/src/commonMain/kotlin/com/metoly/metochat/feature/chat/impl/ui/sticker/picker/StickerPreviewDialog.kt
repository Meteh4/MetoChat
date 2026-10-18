@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.theme.MetoAttachmentColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.sticker.StickerFormats
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_animated
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_in_pack
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_included
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_remove
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_send
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_preview_title
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * A long-pressed sticker at twice its cell size, playing if it is animated, with where it
 * lives under it. Sending from here is the primary action; a pack sticker can be removed, the
 * app's own ones only dismissed.
 */
@Composable
internal fun StickerPreviewDialog(
    tile: StickerTile,
    packName: String?,
    onSend: () -> Unit,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_sticker_preview_title),
        tint = MetoAttachmentColors.Sticker,
        confirm = MetoDialogAction(text = stringResource(Res.string.chat_sticker_preview_send), onClick = onSend),
        alternatives = listOfNotNull(
            onRemove?.let { remove ->
                MetoDialogAction(
                    text = stringResource(Res.string.chat_sticker_preview_remove),
                    onClick = remove,
                    isDestructive = true,
                )
            },
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_sticker_cancel), onClick = onDismiss),
    ) {
        PreviewContent(tile = tile, packName = packName)
    }
}

@Composable
private fun PreviewContent(tile: StickerTile, packName: String?) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        Box(modifier = Modifier.size(PreviewSize), contentAlignment = Alignment.Center) {
            when (tile) {
                is StickerTile.Bundled -> Image(
                    painter = painterResource(tile.sticker.drawable),
                    contentDescription = stringResource(tile.sticker.label),
                    modifier = Modifier.fillMaxSize(),
                )
                is StickerTile.Library -> LibraryStickerImage(sticker = tile.item, isScrolling = false)
            }
        }
        val caption = when (tile) {
            is StickerTile.Bundled -> stringResource(Res.string.chat_sticker_preview_included)
            is StickerTile.Library -> packName?.let { stringResource(Res.string.chat_sticker_preview_in_pack, it) }
        }
        if (caption != null) {
            Text(
                text = caption,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (tile is StickerTile.Library && StickerFormats.normalize(tile.item.mimeType) == StickerFormats.GIF) {
            Text(
                text = stringResource(Res.string.chat_sticker_preview_animated),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

/** Twice a grid cell: large enough to judge the cut-out, small enough for a dialog. */
private val PreviewSize = 168.dp
