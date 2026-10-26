@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.widget

import android.content.Context
import android.content.Intent
import com.metoly.metochat.core.domain.widget.WidgetReloader
import com.metoly.metochat.core.model.widget.WidgetContract

/**
 * Asks the Glance widgets to redraw after the snapshot file changed (ADR 0049 §2). The intent is
 * explicit (component + package), so neither another app nor a receiver added later by a library
 * can trigger a redraw. `WidgetRefreshReceiver` goes async and calls `updateAll` off the main thread.
 */
internal class AndroidWidgetReloader(private val context: Context) : WidgetReloader {

    override fun reload() {
        context.sendBroadcast(
            Intent(WidgetContract.REFRESH_ACTION)
                .setClassName(context.packageName, WidgetContract.REFRESH_RECEIVER),
        )
    }
}
