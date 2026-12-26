@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.ui.file.rememberSaveFileAs as rememberSharedSaveFileAs

@Composable
internal fun rememberSaveFileAs(
    onSaved: () -> Unit,
    onFailed: () -> Unit,
): (localPath: String, fileName: String) -> Unit =
    rememberSharedSaveFileAs(onSaved = onSaved, onFailed = onFailed)
