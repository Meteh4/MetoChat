@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.share

import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import co.touchlab.kermit.Logger

private const val DUPLICATE_LAUNCH_WINDOW_MILLIS: Long = 1_000L

@Composable
public actual fun rememberShareText(): ((String) -> Unit)? {
    val context = LocalContext.current
    return remember(context) {
        var lastLaunchMillis: Long? = null
        val share: (String) -> Unit = { text ->
            val now = SystemClock.elapsedRealtime()
            val previous = lastLaunchMillis
            if (previous == null || now - previous >= DUPLICATE_LAUNCH_WINDOW_MILLIS) {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                lastLaunchMillis = now
                try {
                    context.startActivity(chooser)
                } catch (error: Exception) {
                    // A failed launch can be retried immediately; copying remains available.
                    lastLaunchMillis = null
                    Logger.withTag("ShareText").w { "No activity can share text: ${error.message}" }
                }
            }
        }
        share
    }
}
