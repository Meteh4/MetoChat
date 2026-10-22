@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.domain.sticker.CreateStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.DeleteStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.ImportStickerFilesUseCase
import com.metoly.metochat.core.domain.sticker.LoadStickerPhotoUseCase
import com.metoly.metochat.core.domain.sticker.ObserveRecentStickersUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerBackupStatusUseCase
import com.metoly.metochat.core.domain.sticker.ObserveStickerPacksUseCase
import com.metoly.metochat.core.domain.sticker.RecordStickerUseUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerBackgroundUseCase
import com.metoly.metochat.core.domain.sticker.RemoveStickerUseCase
import com.metoly.metochat.core.domain.sticker.RenameStickerPackUseCase
import com.metoly.metochat.core.domain.sticker.RequestStickerBackupUseCase
import com.metoly.metochat.core.domain.sticker.SaveStickerUseCase

/** Device-local pack management, recent stickers and native photo cutout. */
internal class ChatStickerUseCases(
    val observePacks: ObserveStickerPacksUseCase,
    val observeRecent: ObserveRecentStickersUseCase,
    val observeBackupStatus: ObserveStickerBackupStatusUseCase,
    val requestBackup: RequestStickerBackupUseCase,
    val recordUse: RecordStickerUseUseCase,
    val createPack: CreateStickerPackUseCase,
    val renamePack: RenameStickerPackUseCase,
    val deletePack: DeleteStickerPackUseCase,
    val importStickers: ImportStickerFilesUseCase,
    val saveSticker: SaveStickerUseCase,
    val removeSticker: RemoveStickerUseCase,
    val removeBackground: RemoveStickerBackgroundUseCase,
    val loadPhoto: LoadStickerPhotoUseCase,
    val loadImageBytes: LoadImageBytesUseCase,
)
