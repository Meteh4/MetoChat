@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.settings.usecase

import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.model.settings.ThemePreference

/** Stores [ThemePreference] durably on this device. */
public class SetThemePreferenceUseCase(
    private val repository: ThemePreferencesRepository,
) {
    public suspend operator fun invoke(theme: ThemePreference) {
        repository.setThemePreference(theme)
    }
}
