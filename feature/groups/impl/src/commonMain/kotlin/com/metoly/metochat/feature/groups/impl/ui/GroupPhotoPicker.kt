@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.group.MAX_GROUP_PHOTO_SOURCE_BYTES
import com.metoly.metochat.core.domain.group.PICKED_GROUP_PHOTO_CACHE_DIRECTORY
import com.metoly.metochat.core.domain.group.isPickedGroupPhotoCopy
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_error_invalid_photo
import com.metoly.metochat.feature.groups.impl.resources.groups_error_photo_too_large
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.dialogs.FileKitMode
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.compose.rememberFilePickerLauncher
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.mimeType
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.parent
import io.github.vinceglb.filekit.size
import io.github.vinceglb.filekit.write
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource

/**
 * The picker of a group photo, shared by the Groups tab and the group info screen: the chosen
 * image is copied for upload and handed to [onPicked]; one that cannot be used is told to
 * [onError]. Returns what opens the picker.
 */
@Composable
internal fun rememberGroupPhotoPicker(onPicked: (LocalFile) -> Unit, onError: (StringResource) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    val currentOnError by rememberUpdatedState(onError)
    val launcher = rememberFilePickerLauncher(type = FileKitType.Image, mode = FileKitMode.Single) { selected ->
        selected?.let { platformFile ->
            scope.launch {
                platformFile.toGroupPhotoFileOrNull(onError = { currentOnError(it) })?.let { currentOnPicked(it) }
            }
        }
    }
    return { launcher.launch() }
}

/** The picked photo, copied for upload; or `null` after [onError] has been told why it cannot be used. */
private suspend fun PlatformFile.toGroupPhotoFileOrNull(onError: (StringResource) -> Unit): LocalFile? {
    val sourceSize = runCatching { size() }.getOrDefault(-1L)
    if (sourceSize > MAX_GROUP_PHOTO_SOURCE_BYTES) {
        onError(Res.string.groups_error_photo_too_large)
        return null
    }
    return try {
        toGroupPhotoFile()
    } catch (exception: CancellationException) {
        throw exception
    } catch (exception: Exception) {
        if (exception is GroupPhotoTooLargeException) {
            onError(Res.string.groups_error_photo_too_large)
        } else {
            Logger.withTag("GroupPhotoPicker").w(exception) { "Copying a selected group photo failed" }
            onError(Res.string.groups_error_invalid_photo)
        }
        null
    }
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun PlatformFile.toGroupPhotoFile(): LocalFile = withContext(Dispatchers.IO) {
    val displayName = name
    val detectedMimeType = mimeType()?.toString()
    val folder = FileKit.cacheDir / PICKED_GROUP_PHOTO_CACHE_DIRECTORY / Uuid.random().toString()
    try {
        folder.createDirectories()
        val safeName = displayName.replace('/', '_').replace('\\', '_').take(120)
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: GROUP_PHOTO_FALLBACK_NAME
        val copy = folder / safeName
        copy.write(this@toGroupPhotoFile)
        val sizeBytes = copy.size()
        if (sizeBytes <= 0) throw IllegalStateException("The selected group photo could not be read")
        if (sizeBytes > MAX_GROUP_PHOTO_SOURCE_BYTES) throw GroupPhotoTooLargeException()
        LocalFile(
            uri = copy.path,
            name = displayName.ifBlank { GROUP_PHOTO_FALLBACK_NAME },
            sizeBytes = sizeBytes,
            mimeType = detectedMimeType,
        )
    } catch (exception: CancellationException) {
        withContext(NonCancellable) { folder.delete(mustExist = false, recursively = true) }
        throw exception
    } catch (exception: Exception) {
        withContext(NonCancellable) { folder.delete(mustExist = false, recursively = true) }
        throw exception
    }
}

/** Discard only our own picker copy, never the selected original file. */
internal suspend fun discardPickedGroupPhoto(photo: LocalFile) {
    withContext(Dispatchers.IO) {
        val root = (FileKit.cacheDir / PICKED_GROUP_PHOTO_CACHE_DIRECTORY).path
        if (!isPickedGroupPhotoCopy(photo.uri, root)) return@withContext
        val picked = PlatformFile(photo.uri)
        picked.delete(mustExist = false)
        picked.parent()?.delete(mustExist = false)
    }
}

private class GroupPhotoTooLargeException : IllegalArgumentException()

private const val GROUP_PHOTO_FALLBACK_NAME: String = "group-photo"
