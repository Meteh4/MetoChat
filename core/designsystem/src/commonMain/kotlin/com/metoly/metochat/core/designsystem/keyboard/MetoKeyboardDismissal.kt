@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.keyboard

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * What putting the software keyboard away means for this part of the app, or `null` where the
 * platform has a dismissal of its own (Android's back gesture, the desktop's physical keyboard)
 * and the app must not offer one.
 *
 * Provided once by the navigation shell, for the whole app, and read by the text fields of the
 * design system: a field that holds focus shows a keyboard-down button
 * ([com.metoly.metochat.core.designsystem.component.MetoKeyboardDismissButton]) wherever this is
 * not `null`. `core:designsystem` cannot ask the platform itself — the platform facts live above it
 * (`core:ui` depends on this module) — which is why the shell provides the action instead.
 *
 * It is a **visible control**, not a gesture: the app first answered an outside tap on the shell's
 * root, and that took taps nobody meant to give it (ADR 0061).
 */
public val LocalMetoKeyboardDismissal: ProvidableCompositionLocal<(() -> Unit)?> =
    staticCompositionLocalOf { null }
