@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The [MetoToastState] of the layer the content is in: the screen's own, or the app-wide one where
 * a screen has none. A layer composed **over** it in its own window — a modal sheet
 * ([MetoGlassModalBottomSheet]) — hosts this state inside itself, so the toasts of the layer it
 * covers stay in sight while it is open, and go back to the layer when it closes. A screen that
 * owns a toast state provides it here around its content and its sheets. `null` where there is
 * none.
 */
public val LocalMetoToastState: ProvidableCompositionLocal<MetoToastState?> =
    staticCompositionLocalOf { null }

/**
 * How many modal layers deep the content is: 0 on a screen, one more inside each modal sheet
 * ([MetoGlassModalBottomSheet] provides it). Of the hosts of one [MetoToastState], the one on the
 * deepest layer shows its toasts (see [MetoToastHost]).
 */
public val LocalMetoToastLayer: ProvidableCompositionLocal<Int> = compositionLocalOf { 0 }
