@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/**
 * Android's back button already closes the keyboard first, and its lists have their own dismissal
 * conventions; the shared drag dismissal stays off so the platform is left as it is.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false
