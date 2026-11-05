@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.util.Base64
import android.util.LruCache
import com.metoly.metochat.core.data.widget.AndroidWidgetSnapshotProtection
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import java.io.File
import kotlinx.serialization.json.Json

/**
 * Reads the snapshot the Kotlin publisher wrote (ADR 0049 §2). Called from the Glance receivers,
 * which run in this same app process, so `filesDir` is directly readable — no ContentProvider,
 * database or network access is needed and the widget stays fully offline.
 *
 * File reads and bitmap decoding happen on an IO dispatcher (the callers do the `withContext`):
 * Glance composes on the main thread, and decoding an avatar there would drop frames (Y7). Decoded
 * bitmaps are downsampled to the size the widget actually draws and kept in a small LRU cache keyed
 * by file name and modification time, so scrolling through messages does not decode the same photo
 * again. A malformed file never crashes a widget: the empty state is shown instead.
 */
internal object WidgetSnapshotReader {

    private val json = Json { ignoreUnknownKeys = true }
    private val avatars = LruCache<String, Bitmap>(32)
    private val avatarName = Regex("""avatar_[0-9a-f]+\.img""")

    fun root(context: Context): File = File(context.filesDir, WidgetContract.WIDGETS_DIR)

    /** The last published snapshot, or `null` when the file is missing or damaged. */
    fun read(context: Context): WidgetSnapshot? = try {
        val file = File(root(context), WidgetContract.SNAPSHOT_FILE)
        if (!file.isFile) return null
        if (file.length() > 2_000_000L) return null
        val text = file.readText()
        val opened = AndroidWidgetSnapshotProtection.open(text)
        if (opened != null) return json.decodeFromString(WidgetSnapshot.serializer(), opened)
        // A signed-out marker has no personal data; never accept a legacy plaintext signed-in
        // snapshot (including on upgrade) or a damaged encrypted envelope.
        json.decodeFromString(WidgetSnapshot.serializer(), text).takeIf {
            !it.signedIn && it.chats.isEmpty() && it.messages.isEmpty()
        }
    } catch (error: Exception) {
        // A damaged or half-written file must never crash a widget; show the empty state instead.
        null
    }

    /**
     * Decodes every avatar a widget is about to draw, **before** Glance starts composing on the
     * main thread. Called from `withContext(Dispatchers.IO)` in `provideGlance` (Y7).
     */
    fun avatarsFor(context: Context, fileNames: Collection<String?>, sizeDp: Int): Map<String, Bitmap> =
        fileNames.filterNotNull().distinct().mapNotNull { name ->
            avatar(context, name, sizeDp)?.let { name to it }
        }.toMap()

    /** Decodes a Base64 avatar file into a small circular bitmap, or `null` (initials instead). */
    fun avatar(context: Context, fileName: String?, sizeDp: Int): Bitmap? {
        if (fileName.isNullOrEmpty() || !fileName.matches(avatarName)) return null
        val file = File(File(root(context), WidgetContract.AVATARS_DIR), fileName)
        if (!file.isFile) return null
        val key = "$fileName:${file.lastModified()}:$sizeDp"
        avatars.get(key)?.let { return it }
        return try {
            val bytes = Base64.decode(file.readText(), Base64.DEFAULT)
            if (bytes.isEmpty() || bytes.size > WidgetContract.MAX_AVATAR_BYTES) return null
            val targetPx = (sizeDp * context.resources.displayMetrics.density).toInt().coerceAtLeast(32)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetPx)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
            circularCrop(decoded).also { avatars.put(key, it) }
        } catch (error: Exception) {
            null
        } catch (error: OutOfMemoryError) {
            // A hostile or corrupt image can still be huge when decoded; initials are safer than a
            // crashed widget process. Never swallow anything else (cancellation is not an Error).
            avatars.evictAll()
            null
        }
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int {
        var size = 1
        var largest = maxOf(width, height)
        while (largest / (size * 2) >= target && size < 16) size *= 2
        return size
    }

    /** Glance cannot clip an image to a circle, so the bitmap itself is rounded before it is drawn. */
    private fun circularCrop(source: Bitmap): Bitmap {
        val size = minOf(source.width, source.height).coerceAtLeast(1)
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        val left = (source.width - size) / 2
        val top = (source.height - size) / 2
        canvas.drawBitmap(source, Rect(left, top, left + size, top + size), Rect(0, 0, size, size), paint)
        return output
    }
}
