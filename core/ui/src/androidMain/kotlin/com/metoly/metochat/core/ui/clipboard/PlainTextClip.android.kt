@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.clipboard

import android.content.ClipData
import android.os.Build
import androidx.compose.ui.platform.ClipEntry

public actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry(ClipData.newPlainText(null, text))

public actual val showsSystemCopyConfirmation: Boolean
    get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
