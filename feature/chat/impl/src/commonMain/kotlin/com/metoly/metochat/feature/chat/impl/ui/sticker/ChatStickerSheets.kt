@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.sticker.StickerRef
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.ChatUiState
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import com.metoly.metochat.feature.chat.impl.ui.sticker.picker.StickerPickerSheet

/** A sticker message the user tapped, by the message it came in. */
@Immutable
internal data class OpenedSticker(val messageKey: String, val sticker: StickerUi)

/**
 * The chat's sticker sheets: the picker under the composer and the sheet of a tapped sticker
 * message. Both close before their action reaches the view model, so sending or saving is seen
 * in the chat (and its toast on the screen) rather than behind a modal.
 */
@Composable
internal fun ChatStickerSheets(
    state: ChatUiState,
    isPickerOpen: Boolean,
    onClosePicker: () -> Unit,
    openedSticker: OpenedSticker?,
    onCloseOpenedSticker: () -> Unit,
    pickerToastState: MetoToastState,
    onImportStickers: (packId: String) -> Unit,
    onCreateStickerFromPhoto: (packId: String) -> Unit,
    onAction: (ChatAction) -> Unit,
) {
    if (isPickerOpen) {
        StickerPickerSheet(
            packs = state.stickerPacks,
            recents = state.recentStickers,
            backupStatus = state.stickerBackupStatus,
            activePackId = state.activeStickerPackId,
            toastState = pickerToastState,
            onRetryBackup = { onAction(ChatAction.RetryStickerBackup) },
            onSelectPack = { packId -> onAction(ChatAction.SelectStickerPack(packId)) },
            onCreatePack = { name -> onAction(ChatAction.CreateStickerPack(name)) },
            onRenamePack = { packId, name -> onAction(ChatAction.RenameStickerPack(packId, name)) },
            onDeletePack = { packId -> onAction(ChatAction.DeleteStickerPack(packId)) },
            onImportStickers = onImportStickers,
            onCreateFromPhoto = { packId ->
                onClosePicker()
                onCreateStickerFromPhoto(packId)
            },
            onRemoveSticker = { packId, stickerId -> onAction(ChatAction.RemoveSticker(packId, stickerId)) },
            onPickSticker = { item ->
                onClosePicker()
                val draft = MessageDraft.UploadedSticker(item.toLocalFile())
                onAction(ChatAction.SendSticker(draft, StickerRef.Library(item.packId, item.id)))
            },
            onPickBundled = { id ->
                onClosePicker()
                onAction(ChatAction.SendSticker(MessageDraft.BundledSticker(id), StickerRef.Bundled(id)))
            },
            onDismiss = onClosePicker,
        )
    }
    openedSticker?.let { opened ->
        StickerMessageSheet(
            sticker = opened.sticker,
            asset = state.stickerAssets.firstOrNull { it.messageKey == opened.messageKey },
            packs = state.stickerPacks,
            onAddToPack = { packId ->
                (opened.sticker as? StickerUi.Uploaded)?.let { uploaded ->
                    onCloseOpenedSticker()
                    onAction(ChatAction.SaveStickerToPack(packId, uploaded.image.source, uploaded.image.file.fileName))
                }
            },
            onCreatePack = { name -> onAction(ChatAction.CreateStickerPack(name)) },
            onDismiss = onCloseOpenedSticker,
        )
    }
}
