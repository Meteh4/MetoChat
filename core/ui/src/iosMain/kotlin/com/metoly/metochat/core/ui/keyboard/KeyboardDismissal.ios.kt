@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/**
 * iOS has no keyboard-dismissal key and no back button: dragging the content is the platform's own
 * way out, so the shared drag dismissal applies here.
 */
public actual val dismissesKeyboardOnDrag: Boolean = true
