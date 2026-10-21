@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.settings

import com.metoly.metochat.core.domain.fake.FakeThemePreferencesRepository
import com.metoly.metochat.core.domain.settings.usecase.ObserveThemePreferenceUseCase
import com.metoly.metochat.core.domain.settings.usecase.SetThemePreferenceUseCase
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class ThemePreferenceUseCasesTest {

    @Test
    fun `observe use case exposes stored initial preference`() {
        val repository = FakeThemePreferencesRepository(initial = ThemePreference.Dark)
        val observeTheme = ObserveThemePreferenceUseCase(repository)

        assertEquals(ThemePreference.Dark, observeTheme().value)
    }

    @Test
    fun `set use case updates observed stream across all choices`() = runTest {
        val repository = FakeThemePreferencesRepository()
        val observeTheme = ObserveThemePreferenceUseCase(repository)
        val setTheme = SetThemePreferenceUseCase(repository)

        setTheme(ThemePreference.Light)
        assertEquals(ThemePreference.Light, observeTheme().value)

        setTheme(ThemePreference.Dark)
        assertEquals(ThemePreference.Dark, observeTheme().value)

        setTheme(ThemePreference.System)
        assertEquals(ThemePreference.System, observeTheme().value)
        assertEquals(
            listOf(ThemePreference.Light, ThemePreference.Dark, ThemePreference.System),
            repository.savedPreferences,
        )
    }
}
