package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoShimmer
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_backup_note
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_bundled_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_create
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_create_from_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_delete_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_empty
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_import
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_no_stickers
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_save
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_remove
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.readBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val StickerCellSize = 96.dp
private const val STICKER_PACK_NAME_MAX_LENGTH = 40

/** An offline-first picker and manager for the signed-in user's private sticker packs. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun StickerPickerSheet(
    packs: List<StickerPackUi>,
    activePackId: String?,
    onSelectPack: (String) -> Unit,
    onCreatePack: (String) -> Unit,
    onDeletePack: (String) -> Unit,
    onImportStickers: (String) -> Unit,
    onCreateFromPhoto: (String) -> Unit,
    onRemoveSticker: (packId: String, stickerId: String) -> Unit,
    onPickSticker: (StickerPackItemUi) -> Unit,
    onPickBundled: (id: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val selectedPack = packs.firstOrNull { it.id == activePackId } ?: packs.firstOrNull()
    LaunchedEffect(activePackId, packs) {
        if (selectedPack != null && selectedPack.id != activePackId) onSelectPack(selectedPack.id)
    }
    var isCreateDialogVisible by rememberSaveable { mutableStateOf(false) }
    var isDeleteDialogVisible by rememberSaveable { mutableStateOf(false) }
    val stickerGridState = rememberLazyGridState()

    MetoGlassModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 720.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg)
                .padding(bottom = MetoSpacing.lg),
        ) {
            Text(
                text = stringResource(Res.string.chat_sticker_picker_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = stringResource(Res.string.chat_sticker_backup_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.xs),
                modifier = Modifier.fillMaxWidth(),
            ) {
                packs.forEach { pack ->
                    FilterChip(
                        selected = pack.id == selectedPack?.id,
                        onClick = { onSelectPack(pack.id) },
                        label = { Text(pack.name, maxLines = 1) },
                    )
                }
                FilterChip(
                    selected = false,
                    onClick = { isCreateDialogVisible = true },
                    label = { Text(stringResource(Res.string.chat_sticker_pack_create)) },
                    leadingIcon = { androidx.compose.material3.Icon(painterResource(MetoIcons.Add), contentDescription = null) },
                )
            }

            if (selectedPack == null) {
                Spacer(modifier = Modifier.height(MetoSpacing.md))
                Text(
                    text = stringResource(Res.string.chat_sticker_pack_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.xl),
                )
            } else {
                Spacer(modifier = Modifier.height(MetoSpacing.md))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(selectedPack.name, style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { isDeleteDialogVisible = true }) {
                        Text(stringResource(Res.string.chat_sticker_pack_delete))
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                ) {
                    FilledTonalButton(
                        onClick = { onImportStickers(selectedPack.id) },
                        modifier = Modifier.weight(1f),
                    ) {
                        androidx.compose.material3.Icon(painterResource(MetoIcons.Image), contentDescription = null)
                        Spacer(modifier = Modifier.size(MetoSpacing.xs))
                        Text(stringResource(Res.string.chat_sticker_pack_import))
                    }
                    FilledTonalButton(
                        onClick = { onCreateFromPhoto(selectedPack.id) },
                        modifier = Modifier.weight(1f),
                    ) {
                        androidx.compose.material3.Icon(painterResource(MetoIcons.Image), contentDescription = null)
                        Spacer(modifier = Modifier.size(MetoSpacing.xs))
                        Text(stringResource(Res.string.chat_sticker_pack_create_from_photo))
                    }
                }
                if (selectedPack.stickers.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.chat_sticker_pack_no_stickers),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(vertical = MetoSpacing.lg),
                    )
                } else {
                    LazyVerticalGrid(
                        state = stickerGridState,
                        columns = GridCells.Adaptive(minSize = StickerCellSize),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 300.dp),
                        contentPadding = PaddingValues(vertical = MetoSpacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                    ) {
                        items(selectedPack.stickers, key = { it.id }) { sticker ->
                            StickerLibraryCell(
                                sticker = sticker,
                                isScrolling = stickerGridState.isScrollInProgress,
                                onPick = { onPickSticker(sticker) },
                                onRemove = { onRemoveSticker(selectedPack.id, sticker.id) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(modifier = Modifier.height(MetoSpacing.md))
            Text(
                text = stringResource(Res.string.chat_sticker_bundled_title),
                style = MaterialTheme.typography.titleSmall,
            )
            Spacer(modifier = Modifier.height(MetoSpacing.sm))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
                maxItemsInEachRow = 3,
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
        }
    }

    if (isCreateDialogVisible) {
        CreatePackDialog(
            onDismiss = { isCreateDialogVisible = false },
            onCreate = { name ->
                isCreateDialogVisible = false
                onCreatePack(name)
            },
        )
    }
    if (isDeleteDialogVisible && selectedPack != null) {
        AlertDialog(
            onDismissRequest = { isDeleteDialogVisible = false },
            title = { Text(stringResource(Res.string.chat_sticker_pack_delete)) },
            text = { Text(stringResource(Res.string.chat_sticker_pack_delete_confirm, selectedPack.name)) },
            confirmButton = {
                TextButton(onClick = {
                    isDeleteDialogVisible = false
                    onDeletePack(selectedPack.id)
                }) { Text(stringResource(Res.string.chat_sticker_pack_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { isDeleteDialogVisible = false }) {
Text(stringResource(Res.string.chat_sticker_cancel))
                }
            },
        )
    }
}

@Composable
private fun StickerLibraryCell(
    sticker: StickerPackItemUi,
    isScrolling: Boolean,
    onPick: () -> Unit,
    onRemove: () -> Unit,
) {
    var bytes by remember(sticker.uri) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(sticker.uri, isScrolling) {
        if (isScrolling || bytes != null) return@LaunchedEffect
        bytes = withContext(Dispatchers.IO) {
            try {
                PlatformFile(sticker.uri).readBytes()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
        }
    }
    val stickerBytes = bytes
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(StickerCellSize)
                .clickable(role = Role.Button, onClick = onPick)
                .padding(MetoSpacing.xs),
            contentAlignment = Alignment.Center,
        ) {
            if (stickerBytes == null) {
                if (isScrolling) {
                    AsyncImage(
                        model = sticker.uri,
                        contentDescription = sticker.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.small)
                }
            } else {
                AnimatedStickerImage(
                    source = MediaSource.Local(sticker.uri),
                    mediaBytes = stickerBytes,
                    isScrolling = isScrolling,
                    contentDescription = sticker.name,
                    modifier = Modifier.fillMaxSize(),
                    onDecodeFailed = {},
                    fallback = { isLoading ->
                        if (isLoading) {
                            MetoShimmer(modifier = Modifier.fillMaxSize(), shape = MaterialTheme.shapes.small)
                        } else {
                            AsyncImage(
                                model = sticker.uri,
                                contentDescription = sticker.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    },
                )
            }
        }
        TextButton(onClick = onRemove) {
            Text(stringResource(Res.string.chat_sticker_remove), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun CreatePackDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.chat_sticker_pack_create)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(STICKER_PACK_NAME_MAX_LENGTH) },
                label = { Text(stringResource(Res.string.chat_sticker_pack_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            )
        },
        confirmButton = {
            TextButton(onClick = { onCreate(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(Res.string.chat_sticker_pack_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.chat_sticker_cancel)) }
        },
    )
}
