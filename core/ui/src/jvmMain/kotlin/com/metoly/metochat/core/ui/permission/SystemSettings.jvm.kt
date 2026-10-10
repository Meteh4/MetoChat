package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable

/** Desktop operating systems have no per-app permission page to open. */
@Composable
public actual fun rememberAppSettingsOpener(): (() -> Unit)? = null

/** Desktop has no photo library permission. */
@Composable
public actual fun rememberPhotoSelectionEditor(onFinished: () -> Unit): (() -> Unit)? = null
