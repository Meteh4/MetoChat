package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_upload
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerCellSize = 96.dp
private const val STICKERS_PER_ROW = 3

/** The sticker sheet of the composer: the bundled pack, and an upload from the device's images. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StickerPickerSheet(
    onPickBundled: (id: String) -> Unit,
    onUpload: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
        ) {
            Text(
                text = stringResource(Res.string.chat_sticker_picker_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
                maxItemsInEachRow = STICKERS_PER_ROW,
                modifier = Modifier.fillMaxWidth(),
            ) {
                BundledStickers.all.forEach { sticker ->
                    Box(
                        modifier = Modifier
                            .size(StickerCellSize)
                            .clickable(role = Role.Button) { onPickBundled(sticker.id) }
                            .padding(MetoSpacing.sm),
                    ) {
                        Image(
                            painter = painterResource(sticker.drawable),
                            contentDescription = stringResource(sticker.label),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            FilledTonalButton(onClick = onUpload, modifier = Modifier.fillMaxWidth()) {
                Icon(painter = painterResource(MetoIcons.Image), contentDescription = null)
                Spacer(modifier = Modifier.size(MetoSpacing.sm))
                Text(text = stringResource(Res.string.chat_sticker_upload))
            }
        }
    }
}
