@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.settings.usecase

import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlinx.coroutines.flow.StateFlow

/** Exposes this device's persisted [ThemePreference] stream. */
public class ObserveThemePreferenceUseCase(
    private val repository: ThemePreferencesRepository,
) {
    public operator fun invoke(): StateFlow<ThemePreference> = repository.themePreference
}
