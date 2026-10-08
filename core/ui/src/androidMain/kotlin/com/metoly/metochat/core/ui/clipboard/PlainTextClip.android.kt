package com.metoly.metochat.core.ui.clipboard

import android.content.ClipData
import androidx.compose.ui.platform.ClipEntry

public actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry(ClipData.newPlainText(null, text))
