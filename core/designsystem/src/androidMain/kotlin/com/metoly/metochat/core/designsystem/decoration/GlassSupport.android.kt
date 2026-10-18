@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.decoration

import android.os.Build

// Haze Glass refracts and blurs with RuntimeShader (API 33); below it, it would draw the sharp backdrop.
internal actual val isGlassRenderingSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
