@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoDropdownMenu
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_action_from_photo
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_action_import
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_empty_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_menu
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_no_stickers
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_rename
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_recent_empty_body
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_recent_empty_title
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_section_included
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_section_recent
import com.metoly.metochat.feature.chat.impl.ui.model.StickerPackUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.BundledStickers
import kotlinx.collections.immutable.ImmutableList
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The open section under the shelf: its caption with the sticker count (a pack's also carries
 * the rename/delete menu) and its grid. Recent and empty packs explain themselves in place of
 * the cells; a pack's grid starts with its two action tiles.
 */
@Composable
internal fun StickerSectionPage(
    section: StickerSection,
    packs: ImmutableList<StickerPackUi>,
    recents: ImmutableList<StickerRef>,
    gridState: LazyGridState,
    onRenamePack: (StickerPackUi) -> Unit,
    onDeletePack: (StickerPackUi) -> Unit,
    onImportStickers: (packId: String) -> Unit,
    onCreateFromPhoto: (packId: String) -> Unit,
    onPick: (StickerTile) -> Unit,
    onPreview: (StickerTile) -> Unit,
) {
    when (section) {
        StickerSection.Recent -> {
            val tiles = remember(recents, packs) { recentTiles(recents, packs) }
            SectionCaption(title = stringResource(Res.string.chat_sticker_section_recent), count = tiles.size)
            StickerGrid(
                tiles = tiles,
                state = gridState,
                onPick = onPick,
                onPreview = onPreview,
                emptyState = {
                    StickerGridEmptyState(
                        title = stringResource(Res.string.chat_sticker_recent_empty_title),
                        body = stringResource(Res.string.chat_sticker_recent_empty_body),
                    )
                },
            )
        }
        StickerSection.Included -> {
            val tiles = remember { BundledStickers.all.map(StickerTile::Bundled) }
            SectionCaption(title = stringResource(Res.string.chat_sticker_section_included), count = tiles.size)
            StickerGrid(tiles = tiles, state = gridState, onPick = onPick, onPreview = onPreview)
        }
        is StickerSection.Pack -> {
            val pack = packs.firstOrNull { it.id == section.packId } ?: return
            PackPage(
                pack = pack,
                gridState = gridState,
                onRename = { onRenamePack(pack) },
                onDelete = { onDeletePack(pack) },
                onImportStickers = { onImportStickers(pack.id) },
                onCreateFromPhoto = { onCreateFromPhoto(pack.id) },
                onPick = onPick,
                onPreview = onPreview,
            )
        }
    }
}

@Composable
private fun PackPage(
    pack: StickerPackUi,
    gridState: LazyGridState,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onImportStickers: () -> Unit,
    onCreateFromPhoto: () -> Unit,
    onPick: (StickerTile) -> Unit,
    onPreview: (StickerTile) -> Unit,
) {
    val tiles = remember(pack.stickers) { pack.stickers.map(StickerTile::Library) }
    val fromPhotoLabel = stringResource(Res.string.chat_sticker_action_from_photo)
    val importLabel = stringResource(Res.string.chat_sticker_action_import)
    SectionCaption(title = pack.name, count = tiles.size) {
        PackMenuButton(onRename = onRename, onDelete = onDelete)
    }
    StickerGrid(
        tiles = tiles,
        state = gridState,
        onPick = onPick,
        onPreview = onPreview,
        emptyState = {
            StickerGridEmptyState(
                title = stringResource(Res.string.chat_sticker_pack_empty_title),
                body = stringResource(Res.string.chat_sticker_pack_no_stickers),
            )
        },
        actions = {
            actionTile(FROM_PHOTO_KEY, MetoIcons.PhotoLibrary, fromPhotoLabel, onClick = onCreateFromPhoto)
            actionTile(IMPORT_KEY, MetoIcons.AttachFile, importLabel, onClick = onImportStickers)
        },
    )
}

/** The section's caption with its count as the badge, and whatever the section ends in. */
@Composable
private fun SectionCaption(title: String, count: Int, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MetoSpacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MetoSectionCaption(title = title, modifier = Modifier.weight(1f), badge = count.toString())
        trailing?.invoke()
    }
}

@Composable
private fun PackMenuButton(onRename: () -> Unit, onDelete: () -> Unit) {
    var isMenuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { isMenuOpen = true }) {
            Icon(
                painter = painterResource(MetoIcons.MoreVert),
                contentDescription = stringResource(Res.string.chat_sticker_pack_menu),
            )
        }
        MetoDropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
            item(Res.string.chat_sticker_pack_rename, icon = MetoIcons.Edit, onClick = onRename)
            item(Res.string.chat_sticker_pack_delete, icon = MetoIcons.Delete, isDestructive = true, onClick = onDelete)
        }
    }
}

private const val FROM_PHOTO_KEY = "action-from-photo"
private const val IMPORT_KEY = "action-import"
