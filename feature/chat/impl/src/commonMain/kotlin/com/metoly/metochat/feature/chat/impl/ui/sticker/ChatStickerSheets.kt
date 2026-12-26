@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.feature.chat.impl.ui.ChatAction
import com.metoly.metochat.feature.chat.impl.ui.ChatStickerLibraryState
import com.metoly.metochat.feature.chat.impl.ui.model.StickerAssetUi
import com.metoly.metochat.feature.chat.impl.ui.model.StickerUi
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.StateFlow

/** A sticker message the user tapped, by the message it came in. */
@Immutable
internal data class OpenedSticker(val messageKey: String, val sticker: StickerUi)

/** Contextual actions for a sticker message. The sticker library itself is a separate route. */
@Composable
internal fun ChatStickerSheets(
    stickerLibrary: StateFlow<ChatStickerLibraryState>,
    stickerAssets: StateFlow<ImmutableList<StickerAssetUi>>,
    openedSticker: OpenedSticker?,
    onCloseOpenedSticker: () -> Unit,
    onAction: (ChatAction) -> Unit,
) {
    openedSticker?.let { opened ->
        val library by stickerLibrary.collectAsStateWithLifecycle()
        val assets by stickerAssets.collectAsStateWithLifecycle()
        StickerMessageSheet(
            sticker = opened.sticker,
            asset = assets.firstOrNull { it.messageKey == opened.messageKey },
            packs = library.packs,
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
