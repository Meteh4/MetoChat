@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

@Composable
@Suppress("SameReturnValue") // iOS has no Material You dynamic color scheme; expect/actual contract is nullable.
internal actual fun platformDynamicColorScheme(darkTheme: Boolean): ColorScheme? = null
