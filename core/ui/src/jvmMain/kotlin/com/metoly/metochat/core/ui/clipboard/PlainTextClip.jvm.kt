@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.clipboard

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import java.awt.datatransfer.StringSelection

@OptIn(ExperimentalComposeUiApi::class)
public actual fun plainTextClipEntry(text: String): ClipEntry = ClipEntry(StringSelection(text))

public actual val showsSystemCopyConfirmation: Boolean = false
