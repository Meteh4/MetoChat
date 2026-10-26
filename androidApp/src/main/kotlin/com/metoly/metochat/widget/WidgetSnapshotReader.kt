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
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetSnapshot
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Reads the snapshot the Kotlin publisher wrote (ADR 0049 §2). Called from the Glance receivers,
 * which run in this same app process, so `filesDir` is directly readable — no ContentProvider,
 * database or network access is needed and the widget stays fully offline.
 */
internal object WidgetSnapshotReader {

    private val json = Json { ignoreUnknownKeys = true }

    fun root(context: Context): File = File(context.filesDir, WidgetContract.WIDGETS_DIR)

    /** The last published snapshot, or `null` when the user is signed out or has never opened the app. */
    fun read(context: Context): WidgetSnapshot? = try {
        val file = File(root(context), WidgetContract.SNAPSHOT_FILE)
        if (!file.isFile) return null
        val text = file.readText()
        if (text.isBlank()) return null
        json.decodeFromString(WidgetSnapshot.serializer(), text)
    } catch (error: Exception) {
        // A damaged or half-written file must never crash a widget; show the empty state instead.
        null
    }

    /** Decodes a Base64 avatar file into a square bitmap, or `null` (initials are drawn instead). */
    fun avatar(context: Context, fileName: String?): Bitmap? {
        if (fileName.isNullOrEmpty() || !fileName.matches(AVATAR_NAME)) return null
        return try {
            val file = File(File(root(context), WidgetContract.AVATARS_DIR), fileName)
            if (!file.isFile) return null
            val bytes = Base64.decode(file.readText(), Base64.DEFAULT)
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            circularCrop(decoded)
        } catch (error: Exception) {
            null
        }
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

    /** Only our own `avatar_<hex>.img` names are read — never an arbitrary path from the payload. */
    private val AVATAR_NAME = Regex("""avatar_[0-9a-f]+\.img""")
}
