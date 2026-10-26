@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import androidx.glance.GlanceId
import java.io.File

/**
 * The index of the message a "Latest message" widget instance is showing (ADR 0049 §4).
 *
 * Kept as a tiny per-instance text file next to the snapshot instead of Glance's DataStore state:
 * the widget already reads app-private files, so this needs no extra dependency, and both the
 * composition (`provideGlance`) and the previous/next `ActionCallback` run in this app's process and
 * see the same file. The callback clamps the value, so a shrinking message list can never leave the
 * widget pointing past the end.
 */
internal object WidgetPageIndex {

    fun get(context: Context, glanceId: GlanceId): Int = try {
        file(context, glanceId).takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: 0
    } catch (error: Exception) {
        0
    }

    /** Shifts the index by [direction] (-1 previous, +1 next), clamped to `[0, count - 1]`. */
    fun move(context: Context, glanceId: GlanceId, direction: Int, count: Int) {
        val last = (count - 1).coerceAtLeast(0)
        val next = (get(context, glanceId) + direction).coerceIn(0, last)
        try {
            val target = file(context, glanceId)
            target.parentFile?.mkdirs()
            target.writeText(next.toString())
        } catch (error: Exception) {
            // A missing index only means "start at the newest"; never fail the widget over it.
        }
    }

    private fun file(context: Context, glanceId: GlanceId): File {
        val key = glanceId.toString().hashCode().toUInt().toString(16)
        return File(File(context.filesDir, com.metoly.metochat.core.model.widget.WidgetContract.WIDGETS_DIR), "page_$key.txt")
    }
}
