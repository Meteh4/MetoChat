@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import platform.UIKit.UIApplication

// UIApplication's idle timer is process-wide; all video compositions share these leases.
private val screenAwakeLeases = ScreenAwakeLeases(
    read = { UIApplication.sharedApplication.idleTimerDisabled },
    write = { UIApplication.sharedApplication.idleTimerDisabled = it },
)

@Composable
internal actual fun KeepScreenAwake(active: Boolean) {
    val owner = remember { Any() }
    DisposableEffect(owner, active) {
        if (active) screenAwakeLeases.acquire(owner)
        onDispose { if (active) screenAwakeLeases.release(owner) }
    }
}
