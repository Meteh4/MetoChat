@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.settings

import kotlinx.serialization.Serializable

/**
 * How this device chooses between the light and dark color schemes (`docs/adr/0035-theme-preference.md`).
 *
 * Stored per device rather than per account: the sign-in screen follows it before anyone signs in,
 * and logging out or switching accounts leaves it alone.
 */
@Serializable
public enum class ThemePreference {
    /** Follows the operating system's light or dark appearance. */
    System,

    /** Always renders with the light color scheme. */
    Light,

    /** Always renders with the dark color scheme. */
    Dark,
    ;

    public companion object {
        /** What a fresh installation starts with: follow the system. */
        public val Default: ThemePreference = System
    }
}
