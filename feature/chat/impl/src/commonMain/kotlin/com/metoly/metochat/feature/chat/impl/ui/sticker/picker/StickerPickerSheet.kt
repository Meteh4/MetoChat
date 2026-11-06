@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.component.MetoToastHost
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.sticker.StickerBackupStatus
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_navigate_back
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_subtitle_no_packs
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_picker_title
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSheetHeader
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Full-screen sticker library. The chat is a separate, non-interactive navigation entry below. */
@Composable
internal fun StickerPickerScreen(
    packs: ImmutableList<StickerPackUi>,
    recents: ImmutableList<StickerRef>,
    backupStatus: StickerBackupStatus,
    activePackId: String?,
    toastState: MetoToastState,
    onRetryBackup: () -> Unit,
    onSelectPack: (packId: String) -> Unit,
    onCreatePack: (name: String) -> Unit,
    onRenamePack: (packId: String, name: String) -> Unit,
    onDeletePack: (packId: String) -> Unit,
    onImportStickers: (packId: String) -> Unit,
    onCreateFromPhoto: (packId: String) -> Unit,
    onRemoveSticker: (packId: String, stickerId: String) -> Unit,
    onPickSticker: (StickerPackItemUi) -> Unit,
    onPickBundled: (id: String) -> Unit,
    onBack: () -> Unit,
) {
    val open = rememberOpenSection(packs, recents, activePackId, onSelectPack)
    val dialogs = remember { PickerDialogs() }
    val send: (StickerTile) -> Unit = { tile ->
        when (tile) {
            is StickerTile.Library -> onPickSticker(tile.item)
            is StickerTile.Bundled -> onPickBundled(tile.sticker.id)
        }
    }

    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        PickerBody(
            packs = packs,
            recents = recents,
            backupStatus = backupStatus,
            section = open.section,
            toastState = toastState,
            onRetryBackup = onRetryBackup,
            onSelectSection = open.show,
            onCreatePack = { dialogs.nameRequest = PackNameRequest.Create },
            onRenamePack = { pack -> dialogs.nameRequest = PackNameRequest.Rename(pack.id, pack.name) },
            onDeletePack = { pack -> dialogs.deleteRequest = pack },
            onImportStickers = onImportStickers,
            onCreateFromPhoto = onCreateFromPhoto,
            onPick = send,
            onPreview = { dialogs.preview = it },
            onBack = onBack,
        )
    }
    PickerDialogHost(
        dialogs = dialogs,
        packs = packs,
        onCreatePack = { name ->
            open.awaitPack(name)
            onCreatePack(name)
        },
        onRenamePack = onRenamePack,
        onDeletePack = onDeletePack,
        onRemoveSticker = onRemoveSticker,
        onSend = send,
    )
}

/** The section on screen, how to show another, and how to open a pack once it is created. */
@Immutable
private class OpenSection(
    val section: StickerSection,
    val show: (StickerSection) -> Unit,
    val awaitPack: (name: String) -> Unit,
)

/**
 * The open section is kept across configuration changes by its key. A pack that is deleted
 * while open falls back to where the picker would open fresh, and a pack created from the
 * sheet is shown as soon as it appears in the list. The view model is told of every open pack.
 */
@Composable
private fun rememberOpenSection(
    packs: ImmutableList<StickerPackUi>,
    recents: ImmutableList<StickerRef>,
    activePackId: String?,
    onSelectPack: (packId: String) -> Unit,
): OpenSection {
    var sectionKey by rememberSaveable { mutableStateOf(StickerSection.initial(packs, recents, activePackId).key) }
    val section = remember(sectionKey, packs, recents) {
        val chosen = StickerSection.fromKey(sectionKey)
        val exists = chosen !is StickerSection.Pack || packs.any { it.id == chosen.packId }
        if (exists) chosen else StickerSection.initial(packs, recents, activePackId = null)
    }
    LaunchedEffect(section) { (section as? StickerSection.Pack)?.let { onSelectPack(it.packId) } }
    var awaitedPackName by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(packs) {
        val name = awaitedPackName ?: return@LaunchedEffect
        packs.lastOrNull { it.name == name }?.let {
            sectionKey = it.id
            awaitedPackName = null
        }
    }
    return remember(section) {
        OpenSection(section = section, show = { sectionKey = it.key }, awaitPack = { awaitedPackName = it })
    }
}

/** Which of the picker's dialogs is up, if any; at most one at a time. */
@Stable
private class PickerDialogs {
    var nameRequest: PackNameRequest? by mutableStateOf(null)
    var deleteRequest: StickerPackUi? by mutableStateOf(null)
    var preview: StickerTile? by mutableStateOf(null)
}

@Composable
private fun PickerDialogHost(
    dialogs: PickerDialogs,
    packs: ImmutableList<StickerPackUi>,
    onCreatePack: (name: String) -> Unit,
    onRenamePack: (packId: String, name: String) -> Unit,
    onDeletePack: (packId: String) -> Unit,
    onRemoveSticker: (packId: String, stickerId: String) -> Unit,
    onSend: (StickerTile) -> Unit,
) {
    dialogs.nameRequest?.let { request ->
        PackNameDialog(
            request = request,
            onDismiss = { dialogs.nameRequest = null },
            onConfirm = { name ->
                dialogs.nameRequest = null
                when (request) {
                    PackNameRequest.Create -> onCreatePack(name)
                    is PackNameRequest.Rename -> onRenamePack(request.packId, name)
                }
            },
        )
    }
    dialogs.deleteRequest?.let { pack ->
        DeletePackDialog(
            packName = pack.name,
            onDismiss = { dialogs.deleteRequest = null },
            onDelete = {
                dialogs.deleteRequest = null
                onDeletePack(pack.id)
            },
        )
    }
    dialogs.preview?.let { tile ->
        val library = tile as? StickerTile.Library
        StickerPreviewDialog(
            tile = tile,
            packName = library?.let { packs.firstOrNull { pack -> pack.id == it.item.packId }?.name },
            onSend = {
                dialogs.preview = null
                onSend(tile)
            },
            onRemove = library?.let {
                {
                    dialogs.preview = null
                    onRemoveSticker(it.item.packId, it.item.id)
                }
            },
            onDismiss = { dialogs.preview = null },
        )
    }
}

@Composable
private fun PickerBody(
    packs: ImmutableList<StickerPackUi>,
    recents: ImmutableList<StickerRef>,
    backupStatus: StickerBackupStatus,
    section: StickerSection,
    toastState: MetoToastState,
    onRetryBackup: () -> Unit,
    onSelectSection: (StickerSection) -> Unit,
    onCreatePack: () -> Unit,
    onRenamePack: (StickerPackUi) -> Unit,
    onDeletePack: (StickerPackUi) -> Unit,
    onImportStickers: (packId: String) -> Unit,
    onCreateFromPhoto: (packId: String) -> Unit,
    onPick: (StickerTile) -> Unit,
    onPreview: (StickerTile) -> Unit,
    onBack: () -> Unit,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxHeight()
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            // The header and the backup notice share their spacing: the notice takes no room
            // while the library is safe, so the shelf never sits lower than it has to.
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            painter = painterResource(MetoIcons.ArrowBack),
                            contentDescription = stringResource(Res.string.chat_navigate_back),
                        )
                    }
                    ChatSheetHeader(
                        title = stringResource(Res.string.chat_sticker_picker_title),
                        subtitle = stringResource(
                            if (packs.isEmpty()) {
                                Res.string.chat_sticker_picker_subtitle_no_packs
                            } else {
                                Res.string.chat_sticker_picker_subtitle
                            },
                        ),
                    )
                }
                if (backupStatus !is StickerBackupStatus.UpToDate) {
                    StickerBackupStatusRow(status = backupStatus, onRetry = onRetryBackup)
                }
            }
            StickerShelf(packs = packs, selected = section, onSelect = onSelectSection, onCreatePack = onCreatePack)
            // Each section keeps its own scroll position and starts at the top when opened.
            key(section.key) {
                StickerSectionPage(
                    section = section,
                    packs = packs,
                    recents = recents,
                    gridState = rememberLazyGridState(),
                    onRenamePack = onRenamePack,
                    onDeletePack = onDeletePack,
                    onImportStickers = onImportStickers,
                    onCreateFromPhoto = onCreateFromPhoto,
                    onPick = onPick,
                    onPreview = onPreview,
                )
            }
        }
        MetoToastHost(
            state = toastState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = MetoSpacing.lg, vertical = MetoSpacing.xl),
        )
    }
}
