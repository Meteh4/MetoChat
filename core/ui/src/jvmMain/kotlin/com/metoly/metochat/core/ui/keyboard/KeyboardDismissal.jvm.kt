@file:Suppress("SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/**
 * Desktop has a pointer and a hardware keyboard: a field is left by clicking elsewhere, and there
 * is no software keyboard to dismiss, so the shared drag dismissal stays off.
 */
public actual val dismissesKeyboardOnDrag: Boolean = false
