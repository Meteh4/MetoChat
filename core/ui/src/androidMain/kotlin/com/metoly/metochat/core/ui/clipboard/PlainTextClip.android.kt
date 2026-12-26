@file:Suppress("RedundantSuppression", "SpellCheckingInspection", "AndroidLintAnnotateVersionCheck")

package com.metoly.metochat.core.ui.clipboard

import android.content.ClipData
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.ui.platform.ClipEntry

public actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry(ClipData.newPlainText(null, text))

@get:ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
public actual val showsSystemCopyConfirmation: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
