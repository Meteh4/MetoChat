@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import java.awt.Frame
import java.awt.Window
import java.awt.event.WindowFocusListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/**
 * On desktop (JVM), whether the app window is focused. On mobile platforms this is always `true`
 * while the app is composed, because the OS push channel covers the background case instead.
 *
 * Used by [App] to decide whether a desktop announcement is shown as the in-app banner (focused)
 * or as a native OS notification (backgrounded).
 */
actual fun observeDesktopWindowFocus(): Flow<Boolean> = callbackFlow {
    val window = awaitComposeWindow()
    trySend(window.isFocused)
    val listener = object : WindowFocusListener {
        override fun windowGainedFocus(event: java.awt.event.WindowEvent) {
            trySend(true)
        }

        override fun windowLostFocus(event: java.awt.event.WindowEvent) {
            trySend(false)
        }
    }
    window.addWindowFocusListener(listener)
    awaitClose { window.removeWindowFocusListener(listener) }
}

/**
 * The window Compose Desktop opened, which the shell cannot pass in: [App] is shared with Android
 * and iOS, where there is no window at all. It appears a moment after the application starts, so it
 * is awaited instead of missed.
 */
private suspend fun awaitComposeWindow(): Frame {
    while (true) {
        Window.getWindows().filterIsInstance<Frame>().firstOrNull()?.let { return it }
        delay(WINDOW_POLL_INTERVAL_MS)
    }
}

private const val WINDOW_POLL_INTERVAL_MS: Long = 50
