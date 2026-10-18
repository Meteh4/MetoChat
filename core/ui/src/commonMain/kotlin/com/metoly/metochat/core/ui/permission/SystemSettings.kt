@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable

/**
 * Returns a function that opens this app's page in the system settings, where a permission the
 * user refused for good can be allowed again; `null` where there is no such page (desktop).
 */
@Composable
public expect fun rememberAppSettingsOpener(): (() -> Unit)?
