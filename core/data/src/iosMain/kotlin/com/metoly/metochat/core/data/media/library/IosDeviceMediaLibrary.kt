package com.metoly.metochat.core.data.media.library

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.cacheDir
import io.github.vinceglb.filekit.createDirectories
import io.github.vinceglb.filekit.delete
import io.github.vinceglb.filekit.div
import io.github.vinceglb.filekit.path
import io.github.vinceglb.filekit.size
import kotlin.coroutines.resume
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSPredicate
import platform.Foundation.NSSortDescriptor
import platform.Foundation.NSURL
// Wildcard: the Photos constants (PHAssetMediaType…, PHAuthorizationStatus…) are top-level values.
import platform.Photos.*
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UniformTypeIdentifiers.UTType
import platform.posix.memcpy

/**
 * The Photos library. Items are identified by their `PHAsset` local identifier; there is no
 * readable file URL, so a chosen item is written into the app's cache (from iCloud if needed).
 */
@OptIn(ExperimentalForeignApi::class)
internal class IosDeviceMediaLibrary(private val ioDispatcher: CoroutineDispatcher) : DeviceMediaLibrary {

    private val log = Logger.withTag("DeviceMediaLibrary")

    override val isSupported: Boolean = true

    override fun access(): MediaLibraryAccess = when (PHPhotoLibrary.authorizationStatusForAccessLevel(PHAccessLevelReadWrite)) {
        PHAuthorizationStatusAuthorized -> MediaLibraryAccess.Full
        PHAuthorizationStatusLimited -> MediaLibraryAccess.Limited
        else -> MediaLibraryAccess.Denied
    }

    override suspend fun recent(limit: Int): AppResult<List<DeviceMedia>, MediaLibraryError> {
        if (access() == MediaLibraryAccess.Denied) return AppResult.Failure(MediaLibraryError.AccessDenied)
        return withContext(ioDispatcher) {
            try {
                val options = PHFetchOptions().apply {
                    sortDescriptors = listOf(NSSortDescriptor.sortDescriptorWithKey(CREATION_DATE, ascending = false))
                    predicate = NSPredicate.predicateWithFormat(
                        predicateFormat = "mediaType == $PHAssetMediaTypeImage OR mediaType == $PHAssetMediaTypeVideo",
                        argumentArray = null,
                    )
                    fetchLimit = limit.toULong()
                }
                val result = PHAsset.fetchAssetsWithOptions(options)
                val items = (0 until result.count.toInt()).mapNotNull { index ->
                    (result.objectAtIndex(index.toULong()) as? PHAsset)?.toDeviceMedia()
                }
                AppResult.Success(items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(e) { "Reading the recent media failed" }
                AppResult.Failure(MediaLibraryError.Unknown)
            }
        }
    }

    override suspend fun thumbnail(mediaId: String, sizePx: Int): ByteArray? {
        val asset = asset(mediaId) ?: return null
        val image = suspendCancellableCoroutine<UIImage?> { continuation ->
            val options = PHImageRequestOptions().apply {
                // One callback with the final image (no degraded first pass).
                deliveryMode = PHImageRequestOptionsDeliveryModeHighQualityFormat
                resizeMode = PHImageRequestOptionsResizeModeFast
                networkAccessAllowed = true
            }
            val manager = PHImageManager.defaultManager()
            val requestId = manager.requestImageForAsset(
                asset = asset,
                targetSize = CGSizeMake(sizePx.toDouble(), sizePx.toDouble()),
                contentMode = PHImageContentModeAspectFill,
                options = options,
            ) { result, _ ->
                if (continuation.isActive) continuation.resume(result)
            }
            continuation.invokeOnCancellation { manager.cancelImageRequest(requestId) }
        } ?: return null
        return withContext(ioDispatcher) { UIImageJPEGRepresentation(image, THUMBNAIL_QUALITY)?.toByteArray() }
    }

    @OptIn(ExperimentalUuidApi::class)
    override suspend fun toLocalFile(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError> {
        val asset = asset(media.id) ?: return AppResult.Failure(MediaLibraryError.Unavailable)
        val resources = PHAssetResource.assetResourcesForAsset(asset).mapNotNull { it as? PHAssetResource }
        // The edited version when there is one, else the original.
        val wanted = if (asset.mediaType == PHAssetMediaTypeVideo) {
            listOf(PHAssetResourceTypeFullSizeVideo, PHAssetResourceTypeVideo)
        } else {
            listOf(PHAssetResourceTypeFullSizePhoto, PHAssetResourceTypePhoto)
        }
        val resource = wanted.firstNotNullOfOrNull { type -> resources.firstOrNull { it.type == type } }
            ?: return AppResult.Failure(MediaLibraryError.Unavailable)

        return withContext(ioDispatcher) {
            // A folder per file keeps the original name (the receiver sees it) without collisions.
            val folder = FileKit.cacheDir / PICKED_FOLDER / Uuid.random().toString()
            try {
                folder.createDirectories()
                val name = resource.originalFilename.replace('/', '_').ifBlank { if (media.isVideo) "video.mov" else "photo.jpg" }
                val file = folder / name
                val error = writeResource(resource, NSURL.fileURLWithPath(file.path))
                val sizeBytes = if (error == null) file.size() else 0L
                if (error != null || sizeBytes <= 0) {
                    log.w { "Copying a library item failed: ${error?.localizedDescription}" }
                    folder.delete(mustExist = false, recursively = true)
                    AppResult.Failure(MediaLibraryError.Unavailable)
                } else {
                    val mimeType = UTType.typeWithIdentifier(resource.uniformTypeIdentifier)?.preferredMIMEType
                    AppResult.Success(LocalFile(uri = file.path, name = name, sizeBytes = sizeBytes, mimeType = mimeType))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.w(e) { "Copying a library item failed" }
                AppResult.Failure(MediaLibraryError.Unknown)
            }
        }
    }

    /** Writes [resource] to [destination] (downloading it from iCloud when needed); the error, if any. */
    private suspend fun writeResource(resource: PHAssetResource, destination: NSURL): NSError? =
        suspendCancellableCoroutine { continuation ->
            val options = PHAssetResourceRequestOptions().apply { networkAccessAllowed = true }
            PHAssetResourceManager.defaultManager().writeDataForAssetResource(
                resource = resource,
                toFile = destination,
                options = options,
            ) { error ->
                if (continuation.isActive) continuation.resume(error)
            }
        }

    private fun asset(id: String): PHAsset? =
        PHAsset.fetchAssetsWithLocalIdentifiers(listOf(id), options = null).firstObject as? PHAsset

    private fun PHAsset.toDeviceMedia(): DeviceMedia {
        val isVideo = mediaType == PHAssetMediaTypeVideo
        return DeviceMedia(
            id = localIdentifier,
            isVideo = isVideo,
            durationMillis = if (isVideo && duration > 0) (duration * MILLIS_PER_SECOND).toLong() else null,
        )
    }

    private fun NSData.toByteArray(): ByteArray {
        val size = length.toInt()
        val bytes = ByteArray(size)
        if (size > 0) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
        return bytes
    }

    private companion object {
        const val CREATION_DATE = "creationDate"
        const val PICKED_FOLDER = "picked"
        const val THUMBNAIL_QUALITY = 0.85
        const val MILLIS_PER_SECOND = 1000.0
    }
}
