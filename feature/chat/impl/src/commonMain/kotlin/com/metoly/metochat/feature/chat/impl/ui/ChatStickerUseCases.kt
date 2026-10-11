package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.domain.sticker.CreateStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.DeleteStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.ImportStickerFilesUseCase
import com.metoly.metochat.core.domain.sticker.LoadStickerPhotoUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerPacksUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerBackgroundUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerUseCase
import com.metoly.metochat.core.domain.sticker.SaveStickerUseCase

/** Device-local pack management and native photo cutout. */
internal class ChatStickerUseCases(
    val observePacks: ObserveStickerPacksUseCase,
    val createPack: CreateStickerPackUseCase,
    val deletePack: DeleteStickerPackUseCase,
    val importStickers: ImportStickerFilesUseCase,
    val saveSticker: SaveStickerUseCase,
    val removeSticker: RemoveStickerUseCase,
    val removeBackground: RemoveStickerBackgroundUseCase,
    val loadPhoto: LoadStickerPhotoUseCase,
    val loadImageBytes: LoadImageBytesUseCase,
)
