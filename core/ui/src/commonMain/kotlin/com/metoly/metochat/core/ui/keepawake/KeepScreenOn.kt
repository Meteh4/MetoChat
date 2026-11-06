@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.keepawake

import androidx.compose.runtime.Composable

/**
 * Keeps the screen awake while [enabled] and this composition is on screen, and gives the power
 * saving back when it leaves: a video the user is watching must not be stopped by the screen
 * turning off halfway through, which is otherwise exactly what a 30 second idle timer does.
 *
 * Only media playback asks for it — a photo or a paused video does not, so a viewer left open on a
 * photo still locks the device like any other screen.
 */
@Composable
public expect fun KeepScreenOnEffect(enabled: Boolean)
