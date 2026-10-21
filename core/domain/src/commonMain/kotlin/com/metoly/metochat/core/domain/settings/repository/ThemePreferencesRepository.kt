@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.settings.repository

import com.metoly.metochat.core.model.settings.ThemePreference
import kotlinx.coroutines.flow.StateFlow

/**
 * Device-local display theme preference (`docs/adr/0035-theme-preference.md`).
 *
 * Seeded synchronously from persistent device storage so the very first frame after a cold start
 * or process death renders with the stored theme instead of flashing the system theme first.
 */
public interface ThemePreferencesRepository {

    /** Current theme preference of this device. */
    public val themePreference: StateFlow<ThemePreference>

    /** Persists [theme] on this device across restarts, process death, and sign-outs. */
    public suspend fun setThemePreference(theme: ThemePreference)
}
