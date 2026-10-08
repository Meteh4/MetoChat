package com.metoly.metochat.feature.chat.impl.ui.attachment

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.feature.chat.impl.platform.rememberCameraLauncher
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
)

/**
 * Photo & video picker (multiple), camera and document picker. [onPicked] receives the readable
 * files and how many could not be read.
 */
@Composable
internal fun rememberAttachmentPickers(
    onPicked: (picked: PickedFiles, asDocuments: Boolean) -> Unit,
): AttachmentPickers {
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    val deliver = remember(scope) {
        { files: List<PlatformFile>, asDocuments: Boolean ->
            if (files.isNotEmpty()) {
                scope.launch { currentOnPicked(readPickedFiles(files, asDocuments), asDocuments) }
            }
        }
    }
    val media = rememberFilePickerLauncher(
        type = FileKitType.ImageAndVideo,
        mode = FileKitMode.Multiple(maxItems = MessageLimits.MAX_IMAGES),
    ) { files -> files?.let { deliver(it, false) } }
    val documents = rememberFilePickerLauncher(
        type = FileKitType.File(),
        mode = FileKitMode.Multiple(maxItems = MessageLimits.MAX_IMAGES),
    ) { files -> files?.let { deliver(it, true) } }
    val camera = rememberCameraLauncher { file -> file?.let { deliver(listOf(it), false) } }

    return remember(media, documents, camera) {
        AttachmentPickers(
            pickMedia = { media.launch() },
            takePhoto = camera,
            pickDocuments = { documents.launch() },
        )
    }
}
