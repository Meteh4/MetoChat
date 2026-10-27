@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.model.widget.WidgetContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Provider of the "Chats" widget; declared in the manifest with `chats_widget_info`. */
class ChatsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ChatsWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { id ->
            WidgetConfigStore.remove(context, id)
            WidgetPageIndex.remove(context, id)
        }
    }
}

/** Provider of the "Latest message" widget; declared in the manifest with `messages_widget_info`. */
class MessagesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MessagesWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        appWidgetIds.forEach { id ->
            WidgetConfigStore.remove(context, id)
            WidgetPageIndex.remove(context, id)
        }
    }
}

/**
 * Redraws both widgets after the publisher wrote a fresh snapshot (ADR 0049 §2). The broadcast is
 * an explicit component inside our own package, so no other app can trigger it; `goAsync` keeps the
 * receiver alive while Glance recomposes on a background dispatcher. Reconstruction (rather than
 * `updateAll` on a singleton) keeps each redraw independent: a failed one cannot poison the next.
 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != WidgetContract.REFRESH_ACTION) return
        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                ChatsWidget().updateAll(appContext)
                MessagesWidget().updateAll(appContext)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Logger.withTag("WidgetRefreshReceiver").w(error) { "Could not redraw the widgets" }
            } finally {
                pending.finish()
            }
        }
    }
}
