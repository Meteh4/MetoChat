@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.updateAll
import com.metoly.metochat.core.model.widget.WidgetContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Provider of the "Chats" widget; declared in the manifest with `chats_widget_info`. */
class ChatsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ChatsWidget()
}

/** Provider of the "Latest message" widget; declared in the manifest with `messages_widget_info`. */
class MessagesWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MessagesWidget()
}

/**
 * Redraws both widgets after the publisher wrote a fresh snapshot (ADR 0049 §2). The broadcast is
 * targeted at our own package, so no other app can trigger it; `goAsync` keeps the receiver alive
 * while Glance recomposes on a background dispatcher.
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
            } finally {
                pending.finish()
            }
        }
    }
}
