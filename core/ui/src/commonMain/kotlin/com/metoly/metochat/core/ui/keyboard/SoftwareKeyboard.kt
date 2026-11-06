@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.keyboard

/**
 * Whether the system offers a dismissal of its own for the software keyboard: Android's back
 * gesture and button close it, iOS has none — its keyboard stays up until the app takes it away —
 * and the desktop has no software keyboard to dismiss.
 *
 * A screen that would put the keyboard away itself — a list that answers a scroll with it
 * (ADR 0061) — asks this first. Where the system already answers the gesture, clearing the field's
 * focus would only cost the user their place: on the desktop it would stop Enter from sending.
 */
public expect val hasSystemKeyboardDismissal: Boolean
