@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable

/** Desktop operating systems have no per-app permission page to open. */
@Composable
@Suppress("SameReturnValue") // Desktop has no per-app settings page; expect/actual contract is nullable.
public actual fun rememberAppSettingsOpener(): (() -> Unit)? = null
