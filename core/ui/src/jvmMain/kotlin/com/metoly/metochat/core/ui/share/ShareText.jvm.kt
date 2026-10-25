@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.share

import androidx.compose.runtime.Composable

/** Desktop has no system share sheet: the sheet hides Share and offers Copy link / invite field. */
@Composable
public actual fun rememberShareText(): ((String) -> Unit)? = null
