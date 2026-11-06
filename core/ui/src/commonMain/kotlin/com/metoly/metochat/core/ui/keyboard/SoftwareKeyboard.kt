@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/**
 * Whether the system offers a dismissal of its own for the software keyboard: Android's back
 * gesture and button close it, iOS has none — its keyboard stays up until the app takes it away —
 * and the desktop has no software keyboard to dismiss.
 *
 * The navigation shell asks this once, to decide whether the app offers a keyboard-down button at
 * all (ADR 0061). Where the system already has a dismissal, clearing the field's focus would only
 * cost the user their place: on the desktop it would stop Enter from sending.
 */
public expect val hasSystemKeyboardDismissal: Boolean
