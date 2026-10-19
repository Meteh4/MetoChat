@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.metoly.metochat.core.domain.user.MAX_AVATAR_SOURCE_BYTES
import com.metoly.metochat.core.model.media.LocalFile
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

/** Why a picked image never reached the view model; the screen words it. */
internal enum class ProfilePhotoPickFailure {
    TooLarge,
    Unreadable,
}

/**
 * The platform's image picker for the profile photo. The picked image is copied into the app's
 * cache first because a picker's URI may stop being readable once the picker is gone. The copy is
 * handed to [onPicked] as a [LocalFile] the repository deletes once it is done with it, and a
 * file that is too large or cannot be read is reported to [onFailed] without leaving a copy
 * behind. Returns the launcher.
 */
@Composable
internal fun rememberProfilePhotoPicker(
    onPicked: (LocalFile) -> Unit,
    onFailed: (ProfilePhotoPickFailure) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    val currentOnFailed by rememberUpdatedState(onFailed)
    val launcher = rememberFilePickerLauncher(type = FileKitType.Image, mode = FileKitMode.Single) { selected ->
        val platformFile = selected ?: return@rememberFilePickerLauncher
        scope.launch {
            val sourceSize = runCatching { platformFile.size() }.getOrDefault(-1L)
            if (sourceSize > MAX_AVATAR_SOURCE_BYTES) {
                currentOnFailed(ProfilePhotoPickFailure.TooLarge)
                return@launch
            }
            try {
                currentOnPicked(platformFile.toProfilePhotoFile())
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: ProfilePhotoTooLargeException) {
                currentOnFailed(ProfilePhotoPickFailure.TooLarge)
            } catch (exception: Exception) {
                currentOnFailed(ProfilePhotoPickFailure.Unreadable)
            }
        }
    }
    return { launcher.launch() }
}

@OptIn(ExperimentalUuidApi::class)
private suspend fun PlatformFile.toProfilePhotoFile(): LocalFile = withContext(Dispatchers.IO) {
    val displayName = name
    val detectedMimeType = mimeType()?.toString()
    val folder = FileKit.cacheDir / PROFILE_PHOTO_PICKER_CACHE / Uuid.random().toString()
    try {
        folder.createDirectories()
        val safeName = displayName.replace('/', '_').ifBlank { PROFILE_PHOTO_FALLBACK_NAME }
        val copy = folder / safeName
        copy.write(this@toProfilePhotoFile)
        val sizeBytes = copy.size()
        if (sizeBytes <= 0) throw IllegalStateException("The selected profile photo could not be read")
        if (sizeBytes > MAX_AVATAR_SOURCE_BYTES) throw ProfilePhotoTooLargeException()
        LocalFile(
            uri = copy.path,
            name = displayName.ifBlank { PROFILE_PHOTO_FALLBACK_NAME },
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

private class ProfilePhotoTooLargeException : IllegalArgumentException()

private const val PROFILE_PHOTO_PICKER_CACHE = "picked-avatars"
private const val PROFILE_PHOTO_FALLBACK_NAME = "profile-photo"
