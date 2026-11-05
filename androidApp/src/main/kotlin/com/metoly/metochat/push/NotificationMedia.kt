@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import co.touchlab.kermit.Logger
import com.metoly.metochat.R
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.usecase.LoadImageBytesUseCase
import com.metoly.metochat.core.model.media.MediaSource
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform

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
        payload.sealedPicture?.let { source ->
            val messageId = payload.messageId ?: return null
            // The key exists only inside authenticated sealed content, not in the provider data.
            // Cache a downsized copy for the OS panel; clear it on sign-out with other pictures.
            val name = "sealed_media_${messageId}_${source.key.hashCode()}"
            NotificationImages.cached(context, name)?.let { return NotificationImages.uriFor(context, it) }
            val bitmap = bucketImage(source, PICTURE_PX) ?: return null
            return NotificationImages.uriFor(context, NotificationImages.write(context, name, bitmap))
        }
        payload.stickerId?.let { return bundledSticker(it) }
        val path = payload.attachmentPath ?: return null
        val messageId = payload.messageId ?: path.hashCode().toString()
        val name = "media_$messageId"
        NotificationImages.cached(context, name)?.let { return NotificationImages.uriFor(context, it) }
        val maxSize = if (payload.messageKind == "sticker") STICKER_PX else PICTURE_PX
        val bitmap = bucketImage(path, maxSize) ?: return null
        return NotificationImages.uriFor(context, NotificationImages.write(context, name, bitmap))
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

    private suspend fun bucketImage(path: String, maxSize: Int): Bitmap? =
        bucketImage(MediaSource.Remote(path), maxSize)

    private suspend fun bucketImage(source: MediaSource.Remote, maxSize: Int): Bitmap? {
        val koin = KoinPlatform.getKoinOrNull() ?: return null
        val load = koin.get<LoadImageBytesUseCase>()
        return when (val result = load(source)) {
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
        const val AVATAR_PX = 192
        const val PICTURE_PX = 1280
        const val STICKER_PX = 512
        const val TIMEOUT_MILLIS = 3_000
        const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024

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
