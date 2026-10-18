@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.metoly.metochat.push.PushHousekeeping

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The panel follows the app from here on: an opened chat drops its notification (ADR 0023).
        PushHousekeeping.start(this)
        // Only on a fresh launch: after recreation the same intent was already handled.
        if (savedInstanceState == null) {
            intent?.dataString?.let(::handleDeepLink)
        }
        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let(::handleDeepLink)
    }
}
