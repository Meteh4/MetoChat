@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.ChatUiState
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi

/** A sticker message the user tapped, by the message it came in. */
@Immutable
internal data class OpenedSticker(val messageKey: String, val sticker: StickerUi)

/** Contextual actions for a sticker message. The sticker library itself is a separate route. */
@Composable
internal fun ChatStickerSheets(
    state: ChatUiState,
    openedSticker: OpenedSticker?,
    onCloseOpenedSticker: () -> Unit,
    onAction: (ChatAction) -> Unit,
) {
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
