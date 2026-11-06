@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metoly.metochat.core.designsystem.component.MetoToastKind
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.component.rememberMetoToastState
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.model.sticker.StickerLibraryError
import com.metoly.metochat.core.ui.effect.ObserveAsEvents
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_animation_too_long
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_cutout_unavailable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_file_too_large
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_file_unreadable
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_invalid_pack_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_pack_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_processing_failed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_sticker_not_found
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_storage_failure
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_error_unsupported_file
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_import_skipped
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_imported
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_removed
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_toast_saved
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import com.metoly.metochat.feature.chat.impl.ui.attachment.rememberAttachmentPickers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

/** A full-screen destination; the owning chat is not composed as an interactive overlay. */
@Composable
internal fun StickerPickerDestination(
    conversationId: String,
    initialPackId: String?,
    showSavedToast: Boolean,
    onBack: () -> Unit,
    viewModel: StickerPickerViewModel = koinViewModel { parametersOf(conversationId, initialPackId.orEmpty()) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val toastState = rememberMetoToastState()
    val scope = rememberCoroutineScope()
    val dismissKeyboard = rememberKeyboardDismisser()
    LaunchedEffect(Unit) {
        // The chat remains in Navigation 3's back stack; dismiss once this destination owns the screen too.
        dismissKeyboard()
    }
    var stickerImportTarget by rememberSaveable { mutableStateOf<String?>(null) }
    val pickers = rememberAttachmentPickers { picked, source ->
        when (source) {
            AttachSource.Sticker -> stickerImportTarget?.let { packId ->
                viewModel.importStickers(packId, picked.files, picked.unreadableCount)
            }
            AttachSource.StickerPhoto -> stickerImportTarget?.let { packId ->
                picked.files.firstOrNull()?.let { file ->
                    viewModel.createStickerFromPhoto(packId, file)
                    onBack()
                }
            }
            else -> Unit
        }
    }

    LaunchedEffect(showSavedToast) {
        if (showSavedToast) toastState.show(getString(Res.string.chat_sticker_toast_saved), MetoToastKind.Success)
    }
    ObserveAsEvents(viewModel.effects) { effect ->
        scope.launch {
            when (effect) {
                is StickerPickerEffect.LibraryError -> toastState.show(effect.error.message(), MetoToastKind.Error)
                is StickerPickerEffect.Imported -> {
                    val message = if (effect.skipped == 0) {
                        getPluralString(Res.plurals.chat_sticker_toast_imported, effect.count, effect.count)
                    } else {
                        getString(Res.string.chat_sticker_toast_import_skipped, effect.count, effect.skipped)
                    }
                    toastState.show(message, MetoToastKind.Success)
                }
                StickerPickerEffect.Removed -> toastState.show(
                    getString(Res.string.chat_sticker_toast_removed),
                    MetoToastKind.Success,
                )
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        if (state.loaded) {
            StickerPickerScreen(
                packs = state.packs,
                recents = state.recents,
                backupStatus = state.backupStatus,
                activePackId = state.activePackId,
                toastState = toastState,
                onRetryBackup = viewModel::retryBackup,
                onSelectPack = viewModel::selectPack,
                onCreatePack = viewModel::createPack,
                onRenamePack = viewModel::renamePack,
                onDeletePack = viewModel::deletePack,
                onImportStickers = { packId ->
                    stickerImportTarget = packId
                    pickers.pickStickers()
                },
                onCreateFromPhoto = { packId ->
                    stickerImportTarget = packId
                    pickers.pickStickerPhoto()
                },
                onRemoveSticker = viewModel::removeSticker,
                onPickSticker = { item ->
                    viewModel.sendSticker(item)
                    onBack()
                },
                onPickBundled = { id ->
                    viewModel.sendBundled(id)
                    onBack()
                },
                onBack = onBack,
            )
        } else {
            CircularProgressIndicator()
        }
    }
}

private suspend fun StickerLibraryError.message(): String = when (this) {
    StickerLibraryError.InvalidPackName -> getString(Res.string.chat_sticker_error_invalid_pack_name)
    StickerLibraryError.PackNotFound -> getString(Res.string.chat_sticker_error_pack_not_found)
    StickerLibraryError.StickerNotFound -> getString(Res.string.chat_sticker_error_sticker_not_found)
    StickerLibraryError.UnsupportedFile -> getString(Res.string.chat_sticker_error_unsupported_file)
    StickerLibraryError.FileTooLarge -> getString(Res.string.chat_sticker_error_file_too_large)
    StickerLibraryError.FileUnreadable -> getString(Res.string.chat_sticker_error_file_unreadable)
    StickerLibraryError.BackgroundRemovalUnavailable -> getString(Res.string.chat_sticker_error_cutout_unavailable)
    StickerLibraryError.ProcessingFailed -> getString(Res.string.chat_sticker_error_processing_failed)
    StickerLibraryError.StorageFailure -> getString(Res.string.chat_sticker_error_storage_failure)
    StickerLibraryError.AnimationTooLong -> getString(Res.string.chat_sticker_error_animation_too_long)
}
