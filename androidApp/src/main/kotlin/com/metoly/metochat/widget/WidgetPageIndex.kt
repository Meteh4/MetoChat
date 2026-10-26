@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidgetManager
import com.metoly.metochat.core.model.widget.WidgetContract
import java.io.File

/**
 * The index of the message a "Latest message" widget instance is showing (ADR 0049 §4).
 *
 * Kept as a tiny per-instance text file next to the snapshot instead of Glance's DataStore state:
 * the widget already reads app-private files, so this needs no extra dependency, and both the
 * composition (`provideGlance`) and the previous/next `ActionCallback` run in this app's process and
 * see the same file. The callback clamps the value, so a shrinking message list can never leave the
 * widget pointing past the end. One file per app-widget id also means two instances of the widget
 * never fight over the same page.
 */
internal object WidgetPageIndex {

    /**
     * Glance speaks in `GlanceId`s, the launcher and the configuration Activity in app-widget ids.
     * The documented compatibility conversion is used only to name these small local files.
     */
    fun idOf(context: Context, glanceId: GlanceId): Int = try {
        GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
    } catch (error: IllegalArgumentException) {
        AppWidgetManager.INVALID_APPWIDGET_ID
    }

    fun get(context: Context, appWidgetId: Int): Int = try {
        file(context, appWidgetId).takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull() ?: 0
    } catch (error: Exception) {
        0
    }

    /** Shifts the index by [direction] (-1 previous, +1 next), clamped to `[0, count - 1]`. */
    fun move(context: Context, appWidgetId: Int, direction: Int, count: Int) {
        val last = (count - 1).coerceAtLeast(0)
        val next = (get(context, appWidgetId) + direction).coerceIn(0, last)
        try {
            val target = file(context, appWidgetId)
            target.parentFile?.mkdirs()
            target.writeText(next.toString())
        } catch (error: Exception) {
            // A missing index only means "start at the newest"; never fail the widget over it.
        }
    }

    /** A changed scope starts again at the newest message. */
    fun reset(context: Context, appWidgetId: Int) = remove(context, appWidgetId)

    /** Called when the launcher deletes a widget, so old indices never accumulate (ADR 0049 §7). */
    fun remove(context: Context, appWidgetId: Int) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        file(context, appWidgetId).delete()
    }

    private fun file(context: Context, appWidgetId: Int): File =
        File(File(context.filesDir, WidgetContract.WIDGETS_DIR), "page_$appWidgetId.txt")
}
