package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable

/**
 * Returns a function that opens this app's page in the system settings, where a permission the
 * user refused for good can be allowed again; `null` where there is no such page (desktop).
 */
@Composable
public expect fun rememberAppSettingsOpener(): (() -> Unit)?

/**
 * Returns a function that lets a user who shared only some photos change that selection (Android
 * 14+ asks again, iOS shows its limited-library picker); [onFinished] runs when the system UI
 * closes. `null` where photos cannot be shared partially.
 */
@Composable
public expect fun rememberPhotoSelectionEditor(onFinished: () -> Unit): (() -> Unit)?
