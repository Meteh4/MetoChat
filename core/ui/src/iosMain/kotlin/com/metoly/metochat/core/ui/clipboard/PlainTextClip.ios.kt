@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.clipboard

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry

@OptIn(ExperimentalComposeUiApi::class)
public actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry.withPlainText(text)

public actual val showsSystemCopyConfirmation: Boolean = false
