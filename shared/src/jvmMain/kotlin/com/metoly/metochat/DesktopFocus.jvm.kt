@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import java.awt.EventQueue
import java.awt.Frame
import java.awt.KeyboardFocusManager
import java.awt.Window
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.beans.PropertyChangeListener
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
 *
 * "Focused" means **the application** is in front, not one particular frame: a modal dialog or a
 * second window of the app takes the focus from the main frame without the user leaving the app,
 * and an announcement must not escape to the notification area then.
 */
actual fun observeDesktopWindowFocus(): Flow<Boolean> = callbackFlow {
    val window = awaitComposeWindow()
    trySend(isAppFocused())

    fun report() {
        trySend(isAppFocused())
    }

    val windowListener = object : WindowFocusListener {
        override fun windowGainedFocus(event: WindowEvent) = report()

        override fun windowLostFocus(event: WindowEvent) {
            // Another window of the app may be taking the focus right now: let the current event
            // finish before deciding, so moving between two of our own windows is not a background.
            EventQueue.invokeLater { report() }
        }
    }
    window.addWindowFocusListener(windowListener)

    // A dialog or a second window that appears later is not covered by the listener above; the
    // focus manager announces every change of the application's active window.
    val focusManager = KeyboardFocusManager.getCurrentKeyboardFocusManager()
    val propertyListener = PropertyChangeListener { report() }
    focusManager.addPropertyChangeListener(ACTIVE_WINDOW, propertyListener)
    focusManager.addPropertyChangeListener(FOCUSED_WINDOW, propertyListener)

    awaitClose {
        window.removeWindowFocusListener(windowListener)
        focusManager.removePropertyChangeListener(ACTIVE_WINDOW, propertyListener)
        focusManager.removePropertyChangeListener(FOCUSED_WINDOW, propertyListener)
    }
}

/** The application is in front while any of its windows holds the focus. */
private fun isAppFocused(): Boolean =
    Window.getWindows().any { window -> window.isShowing && window.isFocused }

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

private const val ACTIVE_WINDOW: String = "activeWindow"
private const val FOCUSED_WINDOW: String = "focusedWindow"
private const val WINDOW_POLL_INTERVAL_MS: Long = 50
