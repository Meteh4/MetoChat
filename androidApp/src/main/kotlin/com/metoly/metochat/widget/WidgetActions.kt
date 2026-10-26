@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.widget

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import androidx.glance.GlanceId
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.updateAll
import com.metoly.metochat.MainActivity
import com.metoly.metochat.core.model.widget.WidgetContract
import com.metoly.metochat.core.model.widget.WidgetMessage

/**
 * Actions and keys shared by the two Glance widgets (ADR 0049 §4/§5).
 *
 * A tap opens the app through the same `metochat://chat/<id>` scheme a notification uses
 * (R-NAV-13), optionally carrying `?message=<id>` so the chat scrolls to that message. The URL
 * shape comes from [WidgetContract], the same source the Kotlin publisher and the iOS extension
 * use — no duplicated literals. The "previous / next" controls are Glance action callbacks that
 * move a per-instance index stored in a small file (see [WidgetPageIndex]), then redraw it —
 * RemoteViews cannot do a continuous scroll gesture, so one message is shown at a time and
 * discrete buttons walk the list.
 */
internal object WidgetActions {

    val DIRECTION = ActionParameters.Key<Int>("widget_direction")
    val COUNT = ActionParameters.Key<Int>("widget_count")

    /** Opens a conversation; when [messageId] is set, the chat jumps to and highlights it. */
    fun openChat(context: Context, conversationId: String, messageId: String? = null): Action {
        val url = buildString {
            append(WidgetContract.CHAT_DEEP_LINK_PREFIX).append(conversationId)
            if (messageId != null) {
                append('?').append(WidgetContract.MESSAGE_PARAM).append('=').append(messageId)
            }
        }
        val intent = Intent(Intent.ACTION_VIEW, url.toUri(), context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return actionStartActivity(intent)
    }

    /** Opens the app without a target (sign-in / empty states). */
    fun openApp(context: Context): Action = actionStartActivity(
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
    )

    /** Moves the message page by [direction] (-1 = previous/older, +1 = next/newer). */
    fun page(direction: Int, count: Int): Action = actionRunCallback<MessagesPageCallback>(
        actionParametersOf(DIRECTION to direction, COUNT to count),
    )

    /** A tap anywhere on the message card opens that message's chat, scrolled to the message. */
    fun openMessage(context: Context, message: WidgetMessage): Action =
        openChat(context, message.conversationId, message.messageId)

    /** The very same explicit refresh broadcast the publisher sends after writing a snapshot. */
    fun refreshWidgets(context: Context) {
        context.sendBroadcast(
            Intent(WidgetContract.REFRESH_ACTION)
                .setClassName(context.packageName, WidgetContract.REFRESH_RECEIVER),
        )
    }
}

/** Glance callback: shifts the message index, clamps it to the list, and redraws the widget. */
internal class MessagesPageCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val direction = parameters[WidgetActions.DIRECTION] ?: return
        val count = (parameters[WidgetActions.COUNT] ?: 1).coerceAtLeast(1)
        val appWidgetId = WidgetPageIndex.idOf(context, glanceId)
        WidgetPageIndex.move(context, appWidgetId, direction, count)
        MessagesWidget().updateAll(context)
    }
}
