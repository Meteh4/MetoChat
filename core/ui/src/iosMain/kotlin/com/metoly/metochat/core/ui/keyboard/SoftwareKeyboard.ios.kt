@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/** iOS leaves its keyboard up until the app takes it away: there is no back button to close it. */
public actual val hasSystemKeyboardDismissal: Boolean = false
