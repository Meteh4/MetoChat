@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import kotlinx.coroutines.flow.Flow

/**
 * On desktop (JVM), whether the app window is focused. On mobile platforms this is always `true`
 * while the app is composed, because the OS push channel covers the background case instead.
 *
 * Used by [App] to decide whether a desktop announcement is shown as the in-app banner (focused)
 * or as a native OS notification (backgrounded).
 */
expect fun observeDesktopWindowFocus(): Flow<Boolean>
