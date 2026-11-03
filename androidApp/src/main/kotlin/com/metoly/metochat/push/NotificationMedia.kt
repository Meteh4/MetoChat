@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import co.touchlab.kermit.Logger
import com.metoly.metochat.R
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.notification.AndroidPushSession
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.domain.notification.MlsPushPreview
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.MlsMediaPath
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform

/** A hash-named, locally decoded notification image. No key or filename enters OS extras. */
internal class MlsNotificationPicture(val uri: Uri, val cacheName: String)

/**
 * The pictures of a notification (ADR 0023): who wrote (a round avatar, or a lettered disc), and
 * what they sent (the photo, the video's poster, the sticker). Everything is fetched with short
 * timeouts and kept as files in the notification cache, both so the panel can read them through
 * [NotificationFileProvider] and so the next message from the same person costs no download.
 *
 * Profile photos are public URLs (plain HTTP). Group photos and message media live in the private
 * bucket and go through the app's media repository, which carries the user's session.
 */
internal class NotificationMedia(private val context: Context) {

    private val log = Logger.withTag("PushService")

    /** The avatar as the last notification left it on disk — for the first, instant post. */
    fun cachedAvatar(name: String, url: String?): Bitmap? {
        val file = NotificationImages.cached(context, avatarName(name, url)) ?: return null
        return BitmapFactory.decodeFile(file.path)
    }

    /** The lettered disc that stands in for [name] until (or instead of) a photo; cheap, no I/O. */
    fun placeholderAvatar(name: String): Bitmap = NotificationImages.letterAvatar(name, AVATAR_PX)

    /** A round avatar from [url], or a lettered disc from [name] when absent or when fetching fails. */
    suspend fun avatar(name: String, url: String?): Bitmap {
        cachedAvatar(name, url)?.let { return it }
        val photo = url?.takeIf { it.isNotBlank() }
            ?.let { fetch(it) }
            ?.let { NotificationImages.decode(it, AVATAR_PX) }
            ?.let { NotificationImages.circle(it, AVATAR_PX) }
        if (photo != null) {
            NotificationImages.write(context, avatarName(name, url), photo)
            return photo
        }
        val fallback = NotificationImages.letterAvatar(name, AVATAR_PX)
        if (url.isNullOrBlank()) {
            NotificationImages.write(context, avatarName(name, url), fallback)
        }
        return fallback
    }

    /** A round group photo from the private bucket; `null` without one (the lettered disc applies). */
    suspend fun groupPhoto(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        val name = "group_${path.hashCode()}"
        NotificationImages.cached(context, name)?.let { return BitmapFactory.decodeFile(it.path) }
        val bitmap = bucketImage(path, AVATAR_PX)?.let { NotificationImages.circle(it, AVATAR_PX) } ?: return null
        NotificationImages.write(context, name, bitmap)
        return bitmap
    }

    /**
     * The picture the message carries, as a URI the panel may read: a bundled sticker drawn from
     * the app's resources, or the photo / poster / uploaded sticker from the private bucket.
     */
    suspend fun picture(payload: PushPayload): Uri? {
        // FCM never supplies an MLS decryption key. Do not open a legacy media path that an old
        // worker mistakenly included in an otherwise MLS-labelled push.
        if (payload.isMls) return null
        payload.stickerId?.let { return bundledSticker(it) }
        val path = payload.attachmentPath ?: return null
        val messageId = payload.messageId ?: path.hashCode().toString()
        val name = "media_$messageId"
        NotificationImages.cached(context, name)?.let { return NotificationImages.uriFor(context, it) }
        val maxSize = if (payload.messageKind == "sticker") STICKER_PX else PICTURE_PX
        val bitmap = bucketImage(path, maxSize) ?: return null
        return NotificationImages.uriFor(context, NotificationImages.write(context, name, bitmap))
    }

    /** Only [preview] from the owner-bound native opener may supply a picture. FCM's
     * attachment path, kind, name and caption are ignored; the Storage file remains ciphertext.
     * Return a scaled PNG URI under the app's no-backup notification cache, never its key. */
    suspend fun mlsPicture(
        preview: MlsPushPreview.Preview.Media,
        ownerId: String, conversationId: String, messageId: String, deliveryOrder: Long,
    ): MlsNotificationPicture? {
        if (deliveryOrder <= 0 || AndroidPushSession.currentOwnerIdOrNull() != ownerId) return null
        val name = mlsCacheName(ownerId, conversationId, messageId, deliveryOrder)
        return try {
            val bitmap = when {
                preview.bundledStickerId != null -> BUNDLED_STICKERS[preview.bundledStickerId]
                    ?.let { NotificationImages.vector(context, it, STICKER_PX) }
                preview.picture != null -> openedMlsBitmap(preview.picture,
                    if (preview.kind == MlsPushPreview.MediaKind.Sticker) STICKER_PX else PICTURE_PX)
                else -> null
            } ?: return null
            currentCoroutineContext().ensureActive()
            if (AndroidPushSession.currentOwnerIdOrNull() != ownerId) return null
            val file = NotificationImages.write(context, name, bitmap)
            if (AndroidPushSession.currentOwnerIdOrNull() != ownerId) {
                NotificationImages.delete(context, name)
                return null
            }
            MlsNotificationPicture(NotificationImages.uriFor(context, file), name)
        } catch (cancelled: CancellationException) {
            NotificationImages.delete(context, name)
            throw cancelled
        } catch (_: Exception) {
            // Exceptions from native, Storage or bitmap decoders may include private data.
            NotificationImages.delete(context, name)
            log.w { "An MLS notification picture could not be opened; its text stays." }
            null
        }
    }

    /** The image must be a native-authenticated sealed raster reference, not a provider URL. */
    private suspend fun openedMlsBitmap(source: MediaSource.Remote, maxSize: Int): Bitmap? {
        if (MlsMediaPath.objectNameOrNull(source.path) == null || source.key == null ||
            source.sizeBytes == null || source.sizeBytes !in 1..MAX_MLS_PICTURE_BYTES ||
            source.fileExtension !in MLS_RASTER_EXTENSIONS
        ) return null
        val repository = KoinPlatform.getKoinOrNull()?.getOrNull<MediaRepository>() ?: return null
        val copy = (repository.decryptedCopy(source) as? AppResult.Success)?.data ?: return null
        return withContext(Dispatchers.IO) {
            File(copy).takeIf { it.isFile && it.length() == source.sizeBytes }
                ?.let { NotificationImages.decodeFile(it.path, maxSize) }
        }
    }

    fun discardMlsPicture(name: String?) {
        if (name != null) NotificationImages.delete(context, name)
    }

    /** No routing ID, media key, filename or caption appears in the cache basename. */
    private fun mlsCacheName(ownerId: String, conversationId: String,
        messageId: String, order: Long): String {
        // A new nonce keeps two simultaneous deliveries of the same push from deleting each
        // other's image when one is canceled; the basename still discloses no IDs or keys.
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$ownerId/$conversationId/$messageId/$order/${UUID.randomUUID()}".toByteArray())
        return buildString {
            append("mls_")
            for (byte in digest) {
                append(HEX[(byte.toInt() ushr 4) and 15])
                append(HEX[byte.toInt() and 15])
            }
        }
    }

    private fun bundledSticker(id: String): Uri? {
        val resId = BUNDLED_STICKERS[id] ?: return null
        val name = "sticker_$id"
        val file = NotificationImages.cached(context, name)
            ?: NotificationImages.vector(context, resId, STICKER_PX)
                ?.let { NotificationImages.write(context, name, it) }
            ?: return null
        return NotificationImages.uriFor(context, file)
    }

    private suspend fun bucketImage(path: String, maxSize: Int): Bitmap? {
        val koin = KoinPlatform.getKoinOrNull() ?: return null
        val load = koin.get<LoadImageBytesUseCase>()
        return when (val result = load(MediaSource.Remote(path))) {
            is AppResult.Success -> NotificationImages.decode(result.data, maxSize)
                .also { if (it == null) log.w { "A notification picture could not be decoded; it is left out." } }
            is AppResult.Failure -> {
                log.w { "Fetching a notification picture failed: ${result.error}" }
                null
            }
        }
    }

    private suspend fun fetch(url: String): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                if (connection.responseCode != HttpURLConnection.HTTP_OK) return@runCatching null
                if (connection.contentLengthLong > MAX_DOWNLOAD_BYTES) return@runCatching null
                connection.inputStream.use { it.readBytes() }.takeIf { it.size in 1..MAX_DOWNLOAD_BYTES }
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun avatarName(name: String, url: String?): String =
        if (url.isNullOrBlank()) "letter_${name.hashCode()}" else "avatar_${url.hashCode()}"

    private companion object {
        private val MLS_RASTER_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp")
        private const val HEX = "0123456789abcdef"
        const val AVATAR_PX = 192
        const val PICTURE_PX = 1280
        const val STICKER_PX = 512
        const val TIMEOUT_MILLIS = 3_000
        const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
        const val MAX_MLS_PICTURE_BYTES = MessageLimits.MAX_FILE_BYTES

        /** The stickers shipped with the app, by the id a message carries (BundledStickers.kt). */
        val BUNDLED_STICKERS: Map<String, Int> = mapOf(
            "heart" to R.drawable.sticker_heart,
            "star" to R.drawable.sticker_star,
            "sun" to R.drawable.sticker_sun,
            "cloud" to R.drawable.sticker_cloud,
            "moon" to R.drawable.sticker_moon,
            "bolt" to R.drawable.sticker_bolt,
        )
    }
}
