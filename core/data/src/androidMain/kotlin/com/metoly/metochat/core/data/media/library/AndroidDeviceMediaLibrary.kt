package com.metoly.metochat.core.data.media.library

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.library.DeviceMediaLibrary
import com.metoly.metochat.core.model.media.DeviceMedia
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.MediaLibraryAccess
import com.metoly.metochat.core.model.media.MediaLibraryError
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/**
 * The MediaStore photos and videos. Items are identified by their `content://` URI, which the
 * message pipeline reads directly (no copy). Thumbnails come from the system thumbnail cache.
 */
internal class AndroidDeviceMediaLibrary(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) : DeviceMediaLibrary {

    private val log = Logger.withTag("DeviceMediaLibrary")
    private val resolver: ContentResolver get() = context.contentResolver

    override val isSupported: Boolean = true

    override fun access(): MediaLibraryAccess = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (isGranted(Manifest.permission.READ_MEDIA_IMAGES) || isGranted(Manifest.permission.READ_MEDIA_VIDEO)) -> MediaLibraryAccess.Full
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            isGranted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> MediaLibraryAccess.Limited
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            isGranted(Manifest.permission.READ_EXTERNAL_STORAGE) -> MediaLibraryAccess.Full
        else -> MediaLibraryAccess.Denied
    }

    override suspend fun recent(limit: Int): AppResult<List<DeviceMedia>, MediaLibraryError> = withContext(ioDispatcher) {
        try {
            AppResult.Success(queryRecent(limit))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            log.w(e) { "Reading the recent media was refused" }
            AppResult.Failure(MediaLibraryError.AccessDenied)
        } catch (e: Exception) {
            log.w(e) { "Reading the recent media failed" }
            AppResult.Failure(MediaLibraryError.Unknown)
        }
    }

    override suspend fun thumbnail(mediaId: String, sizePx: Int): ByteArray? = withContext(ioDispatcher) {
        val uri = Uri.parse(mediaId)
        // Lets Coil cancel the decoding of a cell that scrolled away.
        val signal = CancellationSignal()
        val cancellation = currentCoroutineContext().job.invokeOnCompletion { signal.cancel() }
        try {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.loadThumbnail(uri, Size(sizePx, sizePx), signal)
            } else {
                legacyThumbnail(uri)
            } ?: return@withContext null
            try {
                ByteArrayOutputStream().use { output ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, THUMBNAIL_QUALITY, output)
                    output.toByteArray()
                }
            } finally {
                bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.d(e) { "No thumbnail for a library item" }
            null
        } finally {
            cancellation.dispose()
        }
    }

    override suspend fun toLocalFile(media: DeviceMedia): AppResult<LocalFile, MediaLibraryError> = withContext(ioDispatcher) {
        val uri = Uri.parse(media.id)
        try {
            val file = resolver.query(uri, FILE_PROJECTION, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE))
                val mimeType = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)) ?: resolver.getType(uri)
                val name = cursor.getString(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME))
                    ?.takeIf { it.isNotBlank() }
                    ?: fallbackName(uri, media.isVideo, mimeType)
                if (sizeBytes <= 0) null else LocalFile(uri = media.id, name = name, sizeBytes = sizeBytes, mimeType = mimeType)
            }
            if (file == null) AppResult.Failure(MediaLibraryError.Unavailable) else AppResult.Success(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            log.w(e) { "Reading a library item was refused" }
            AppResult.Failure(MediaLibraryError.AccessDenied)
        } catch (e: Exception) {
            log.w(e) { "Reading a library item failed" }
            AppResult.Failure(MediaLibraryError.Unknown)
        }
    }

    private fun queryRecent(limit: Int): List<DeviceMedia> {
        val collection = MediaStore.Files.getContentUri(EXTERNAL_VOLUME)
        val projection = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.MediaColumns.DURATION)
        }.toTypedArray()
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?) AND ${MediaStore.MediaColumns.SIZE} > 0"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val cursor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val arguments = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, selectionArgs)
                putStringArray(
                    ContentResolver.QUERY_ARG_SORT_COLUMNS,
                    arrayOf(MediaStore.MediaColumns.DATE_ADDED, MediaStore.Files.FileColumns._ID),
                )
                putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
            }
            resolver.query(collection, projection, arguments, null)
        } else {
            // Older providers ignore a limit argument: only the first rows are read below.
            val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC, ${MediaStore.Files.FileColumns._ID} DESC"
            resolver.query(collection, projection, selection, selectionArgs, sortOrder)
        }
        return cursor?.use {
            val idColumn = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeColumn = it.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val durationColumn = it.getColumnIndex(MediaStore.MediaColumns.DURATION)
            buildList {
                while (size < limit && it.moveToNext()) {
                    val isVideo = it.getInt(typeColumn) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                    val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    add(
                        DeviceMedia(
                            id = ContentUris.withAppendedId(base, it.getLong(idColumn)).toString(),
                            isVideo = isVideo,
                            durationMillis = if (isVideo && durationColumn >= 0 && !it.isNull(durationColumn)) {
                                it.getLong(durationColumn).takeIf { millis -> millis > 0 }
                            } else {
                                null
                            },
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    /** Before Android 10 the thumbnail cache is reached through the deprecated Thumbnails tables. */
    @Suppress("DEPRECATION")
    private fun legacyThumbnail(uri: Uri): Bitmap? {
        val id = ContentUris.parseId(uri)
        return if (uri.toString().startsWith(MediaStore.Video.Media.EXTERNAL_CONTENT_URI.toString())) {
            MediaStore.Video.Thumbnails.getThumbnail(resolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        } else {
            MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        }
    }

    private fun fallbackName(uri: Uri, isVideo: Boolean, mimeType: String?): String {
        val extension = mimeType?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
            ?: if (isVideo) "mp4" else "jpg"
        return "${if (isVideo) "video" else "photo"}_${ContentUris.parseId(uri)}.$extension"
    }

    private fun isGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val EXTERNAL_VOLUME = "external"
        const val THUMBNAIL_QUALITY = 85
        val FILE_PROJECTION = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        )
    }
}
