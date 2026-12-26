@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.platform.rememberCameraLauncher
import com.metoly.metochat.feature.chat.impl.ui.model.AttachSource
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import kotlinx.coroutines.launch

/**
 * The system pickers of the composer.
 *
 * @property takePhoto `null` where there is no camera UI (desktop).
 */
@Stable
internal class AttachmentPickers(
    val pickMedia: () -> Unit,
    val takePhoto: (() -> Unit)?,
    val pickDocuments: () -> Unit,
    val pickAudio: () -> Unit,
    val pickStickers: () -> Unit,
    val pickStickerPhoto: () -> Unit,
)

/**
 * Photo & video picker (multiple), camera, document picker and audio picker. [onPicked] receives
 * the readable files, how many could not be read, and where they came from.
 */
@Composable
internal fun rememberAttachmentPickers(
    onPicked: (picked: PickedFiles, source: AttachSource) -> Unit,
): AttachmentPickers {
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    val deliver = remember(scope) {
        { files: List<PlatformFile>, source: AttachSource ->
            if (files.isNotEmpty()) {
                scope.launch {
                    currentOnPicked(readPickedFiles(files, fromFilePicker = source != AttachSource.Media), source)
                }
            }
        }
    }
    val media = rememberFilePickerLauncher(
        type = FileKitType.ImageAndVideo,
        mode = FileKitMode.Multiple(maxItems = MessageLimits.MAX_IMAGES),
    ) { files -> files?.let { deliver(it, AttachSource.Media) } }
    val documents = rememberFilePickerLauncher(
        type = FileKitType.File(),
        mode = FileKitMode.Multiple(maxItems = MessageLimits.MAX_IMAGES),
    ) { files -> files?.let { deliver(it, AttachSource.Documents) } }
    val audio = rememberFilePickerLauncher(
        type = FileKitType.File(MessageLimits.AUDIO_FILE_EXTENSIONS),
        mode = FileKitMode.Multiple(maxItems = MessageLimits.MAX_IMAGES),
    ) { files -> files?.let { deliver(it, AttachSource.Audio) } }
    val camera = rememberCameraLauncher { file -> file?.let { deliver(listOf(it), AttachSource.Media) } }
    val stickers = rememberFilePickerLauncher(
        type = FileKitType.File(setOf("webp", "png", "gif")),
        mode = FileKitMode.Multiple(maxItems = 30),
    ) { files -> files?.let { deliver(it, AttachSource.Sticker) } }
    val stickerPhoto = rememberFilePickerLauncher(
        type = FileKitType.Image,
        mode = FileKitMode.Single,
    ) { file -> file?.let { deliver(listOf(it), AttachSource.StickerPhoto) } }

    return remember(media, documents, audio, camera, stickers, stickerPhoto) {
        AttachmentPickers(
            pickMedia = { media.launch() },
            takePhoto = camera,
            pickDocuments = { documents.launch() },
            pickAudio = { audio.launch() },
            pickStickers = { stickers.launch() },
            pickStickerPhoto = { stickerPhoto.launch() },
        )
    }
}
