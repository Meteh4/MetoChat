@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView

// Only active leases are retained; Compose effects acquire and release on the main thread.
private val leasesByView = mutableMapOf<View, ScreenAwakeLeases>()

@Composable
internal actual fun KeepScreenAwake(active: Boolean) {
    val view = LocalView.current
    val owner = remember(view) { Any() }
    DisposableEffect(view, owner, active) {
        if (active) {
            val leases = leasesByView.getOrPut(view) {
                ScreenAwakeLeases(read = { view.keepScreenOn }, write = { view.keepScreenOn = it })
            }
            leases.acquire(owner)
            onDispose {
                leases.release(owner)
                if (leases.isEmpty && leasesByView[view] === leases) leasesByView.remove(view)
            }
        } else {
            onDispose { }
        }
    }
}
