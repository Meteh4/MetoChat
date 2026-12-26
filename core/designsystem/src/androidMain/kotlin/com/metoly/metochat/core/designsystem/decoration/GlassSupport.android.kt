@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "AndroidLintAnnotateVersionCheck")

package com.metoly.metochat.core.designsystem.decoration

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast

// Haze Glass refracts and blurs with RuntimeShader (API 33); below it, it would draw the sharp backdrop.
@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
internal actual val isGlassRenderingSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
