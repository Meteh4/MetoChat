@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color

internal actual val usesNativeWindowReveal: Boolean = false

internal actual fun primePlatformRevealReadback(): Boolean = false

internal actual fun startPlatformWindowReveal(
    tapOriginOnScreenPx: Offset?,
    density: Float,
    rimColor: Color,
): PlatformWindowRevealHandle? = null
