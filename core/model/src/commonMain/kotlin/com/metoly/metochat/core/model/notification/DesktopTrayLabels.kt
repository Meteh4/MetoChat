@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.notification

import kotlinx.serialization.Serializable

/**
 * The words of the system tray menu, resolved from the app's resources by the UI layer and handed to
 * the platform that draws the menu (PROJECT_RULES R-LANG-3, ADR 0042 §6).
 *
 * A tray menu is drawn by the operating system, not by Compose, so it cannot read a compose resource
 * where it is built; the shell resolves the labels once and passes them down.
 */
@Serializable
public data class DesktopTrayLabels(
    /** Brings the window forward. */
    public val open: String,
    /** Ends the process. */
    public val quit: String,
)
