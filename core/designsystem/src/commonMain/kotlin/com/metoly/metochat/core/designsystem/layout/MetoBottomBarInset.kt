@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.layout

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Height of a floating bottom bar drawn above the current screen, measured from the bottom of
 * the window (system navigation bar included). Screens hosted under such a bar add it to their
 * bottom content padding so the last items can scroll above the bar. `0.dp` when there is no bar.
 */
public val LocalMetoBottomBarInset: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }
