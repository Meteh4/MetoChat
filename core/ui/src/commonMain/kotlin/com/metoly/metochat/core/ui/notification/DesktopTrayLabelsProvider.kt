@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.notification

import com.metoly.metochat.core.model.notification.DesktopTrayLabels
import com.metoly.metochat.core.ui.resources.Res
import com.metoly.metochat.core.ui.resources.ui_tray_open
import com.metoly.metochat.core.ui.resources.ui_tray_quit
import org.jetbrains.compose.resources.getString

/**
 * The tray menu's words, read from the app's resources.
 *
 * It is a suspending function rather than a composable because the menu is built by the operating
 * system, outside any composition: the shell resolves the labels once and hands them to the platform
 * that draws the tray (ADR 0042 §6, PROJECT_RULES R-LANG-3).
 */
public suspend fun desktopTrayLabels(): DesktopTrayLabels = DesktopTrayLabels(
    open = getString(Res.string.ui_tray_open),
    quit = getString(Res.string.ui_tray_quit),
)
