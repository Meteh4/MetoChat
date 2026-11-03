@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Bitmaps for the notification panel: decoding within a size budget, round avatars, a lettered
 * disc when there is no photo, and the cache files the panel reads through
 * [NotificationFileProvider] (ADR 0023).
 */
internal object NotificationImages {

    private const val CACHE_DIRECTORY = "notifications"
    private const val MAX_FILE_AGE_MILLIS = 2L * 24 * 60 * 60 * 1000
    private const val MAX_SOURCE_EDGE = 32_768
    private const val MAX_DECODE_PIXELS = 4_000_000L
    private val SAFE_CACHE_NAME = Regex("[A-Za-z0-9_-]{1,100}")

    private val AVATAR_COLOURS = intArrayOf(
        0xFF4C56AF.toInt(), 0xFF00897B.toInt(), 0xFFD81B60.toInt(), 0xFF6D4C41.toInt(),
        0xFF3949AB.toInt(), 0xFF8E24AA.toInt(), 0xFF039BE5.toInt(), 0xFFF4511E.toInt(),
    )

    /** Decodes [bytes] with the longer side at most [maxSize] pixels; `null` for anything else. */
    fun decode(bytes: ByteArray, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSize) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    /** Decode an MLS-opened local file without loading the original image into a byte array.
     * Reject absurd dimensions and bound the decoded bitmap even for a very large photo. */
    fun decodeFile(path: String, maxSize: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width !in 1..MAX_SOURCE_EDGE || height !in 1..MAX_SOURCE_EDGE) return null
        var sample = 1
        while (maxOf(width, height) / sample > maxSize ||
            width.toLong() * height / (sample.toLong() * sample) > MAX_DECODE_PIXELS
        ) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }

    /** The center square of [bitmap] clipped to a circle, [size] pixels across. */
    fun circle(bitmap: Bitmap, size: Int): Bitmap {
        val output = createBitmap(size, size)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawOval(RectF(0f, 0f, size.toFloat(), size.toFloat()), paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val side = minOf(bitmap.width, bitmap.height)
        val left = (bitmap.width - side) / 2
        val top = (bitmap.height - side) / 2
        canvas.drawBitmap(bitmap, Rect(left, top, left + side, top + side), Rect(0, 0, size, size), paint)
        return output
    }

    /** A disc in a color drawn from [name] with its first letter, as the app's avatars fall back. */
    fun letterAvatar(name: String, size: Int): Bitmap {
        val output = createBitmap(size, size)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = AVATAR_COLOURS[name.hashCode().mod(AVATAR_COLOURS.size)]
        canvas.drawOval(RectF(0f, 0f, size.toFloat(), size.toFloat()), paint)
        val letter = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
        paint.color = Color.WHITE
        paint.textSize = size * 0.46f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        val baseline = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, size / 2f, baseline, paint)
        return output
    }

    /** Renders a vector drawable at [size] pixels square; `null` when the resource is missing. */
    fun vector(context: Context, @DrawableRes resId: Int, size: Int): Bitmap? =
        ContextCompat.getDrawable(context, resId)?.toBitmap(size, size)

    /** Writes [bitmap] as PNG into the notification cache and returns the file. */
    fun write(context: Context, name: String, bitmap: Bitmap): File {
        require(SAFE_CACHE_NAME.matches(name)) { "Invalid notification cache name" }
        val dir = directory(context)
        val file = File(dir, "$name.png")
        val temp = File.createTempFile("$name.", ".tmp", dir)
        try {
            FileOutputStream(temp).use {
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) {
                    throw IOException("Notification PNG encoding failed")
                }
            }
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
        } catch (error: Throwable) {
            temp.delete()
            // MLS names contain a fresh nonce; no published alert could still own a partial file.
            if (MlsNotificationCacheNames.isMls(name)) file.delete()
            throw error
        }
        return file
    }

    /** The cached file [name], or `null` when it is not there. */
    fun cached(context: Context, name: String): File? =
        name.takeIf(SAFE_CACHE_NAME::matches)
            ?.let { File(directory(context), "$it.png") }
            ?.takeIf { it.isFile && it.length() > 0 }

    /** Drop a picture prepared for a notification that was dismissed or changed owner mid-load. */
    fun delete(context: Context, name: String) {
        if (MlsNotificationCacheNames.isMls(name)) File(directory(context), "$name.png").delete()
    }

    /** Delete only this app's hash-named MLS thumbnail, never an arbitrary provider URI. */
    fun deleteReferencedMls(context: Context, uri: Uri?) {
        val name = referencedMlsName(context, uri) ?: return
        delete(context, name)
    }

    /** Account switches erase old/unknown pictures without racing a new owner's in-flight PNG.
     * Keep the current owner's already published old-format images across an app upgrade. */
    fun retainOwner(context: Context, ownerId: String, displayedUris: List<Uri?>) {
        val displayed = displayedUris.mapNotNull { referencedMlsName(context, it) }
            .map { "$it.png" }.toSet()
        val prefix = MlsNotificationCacheNames.ownerPrefix(ownerId)
        directory(context).listFiles()?.forEach { file ->
            if (file.name !in displayed && !(file.name.startsWith(prefix) &&
                    MlsNotificationCacheNames.belongsToOwner(file.name, ownerId))) {
                file.delete()
            }
        }
    }

    private fun referencedMlsName(context: Context, uri: Uri?): String? {
        if (uri?.scheme != "content" || uri.authority != NotificationFileProvider.authority(context) ||
            uri.pathSegments.firstOrNull() != CACHE_DIRECTORY) return null
        val fileName = uri.lastPathSegment ?: return null
        return fileName.takeIf { it.endsWith(".png") }?.removeSuffix(".png")
            ?.takeIf(MlsNotificationCacheNames::isMls)
    }

    /** A content URI for [file] that the notification panel may read. */
    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, NotificationFileProvider.authority(context), file)

    /** Drops cache files older than two days; pictures of notifications long gone. */
    fun prune(context: Context) {
        val cutoff = System.currentTimeMillis() - MAX_FILE_AGE_MILLIS
        directory(context).listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.delete() }
    }

    /** Drops every cached picture (sign-out). */
    fun clear(context: Context) {
        directory(context).listFiles()?.forEach { it.delete() }
    }

    private fun directory(context: Context): File = File(context.cacheDir, CACHE_DIRECTORY).apply { mkdirs() }
}
