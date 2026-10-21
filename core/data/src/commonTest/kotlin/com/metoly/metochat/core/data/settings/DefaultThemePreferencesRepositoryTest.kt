@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import com.metoly.metochat.core.model.settings.ThemePreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultThemePreferencesRepositoryTest {

    @Test
    fun `fresh store defaults synchronously to System`() = runTest {
        val store = InMemoryDevicePreferencesDataSource()
        val repository = DefaultThemePreferencesRepository(
            store = store,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(ThemePreference.System, repository.themePreference.value)
    }

    @Test
    fun `persisted preference survives process death immediately on re-instantiation`() = runTest {
        val persistentDisk = InMemoryDevicePreferencesDataSource()
        val dispatcher = StandardTestDispatcher(testScheduler)

        // First process: user switches the device theme to Dark.
        val beforeKill = DefaultThemePreferencesRepository(persistentDisk, dispatcher)
        beforeKill.setThemePreference(ThemePreference.Dark)

        // Simulated process death: discard the old repository instance without running any coroutine
        // on the new one — the very first synchronous read must already be Dark (no System flash).
        val afterProcessDeath = DefaultThemePreferencesRepository(persistentDisk, dispatcher)
        assertEquals(ThemePreference.Dark, afterProcessDeath.themePreference.value)
    }

    @Test
    fun `rapid sequential updates preserve latest choice in memory and on disk`() = runTest {
        val persistentDisk = InMemoryDevicePreferencesDataSource()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = DefaultThemePreferencesRepository(persistentDisk, dispatcher)

        repository.setThemePreference(ThemePreference.Light)
        repository.setThemePreference(ThemePreference.Dark)
        repository.setThemePreference(ThemePreference.System)
        repository.setThemePreference(ThemePreference.Light)

        assertEquals(ThemePreference.Light, repository.themePreference.value)
        assertEquals(
            ThemePreference.Light,
            DefaultThemePreferencesRepository(persistentDisk, dispatcher).themePreference.value,
        )
    }

    @Test
    fun `cancelling caller scope while flush is queued still persists the selection`() = runTest {
        val persistentDisk = InMemoryDevicePreferencesDataSource()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = DefaultThemePreferencesRepository(persistentDisk, dispatcher)

        // Emulates dismissing the screen / sheet before the IO dispatcher gets scheduled.
        val callerJob = launch {
            repository.setThemePreference(ThemePreference.Dark)
        }
        advanceUntilIdle()
        callerJob.cancelAndJoin()

        assertEquals(ThemePreference.Dark, repository.themePreference.value)
        assertEquals(
            ThemePreference.Dark,
            DefaultThemePreferencesRepository(persistentDisk, dispatcher).themePreference.value,
        )
    }

    @Test
    fun `corrupt or unrecognized wire string falls back cleanly to System`() = runTest {
        val store = InMemoryDevicePreferencesDataSource(
            initial = mapOf(DefaultThemePreferencesRepository.THEME_PREFERENCE_KEY to "solarized-neon"),
        )
        val repository = DefaultThemePreferencesRepository(
            store = store,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(ThemePreference.System, repository.themePreference.value)
    }

    @Test
    fun `uppercase or padded wire strings decode cleanly to the matching preference`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val darkStore = InMemoryDevicePreferencesDataSource(
            initial = mapOf(DefaultThemePreferencesRepository.THEME_PREFERENCE_KEY to "  DARK\n"),
        )
        val lightStore = InMemoryDevicePreferencesDataSource(
            initial = mapOf(DefaultThemePreferencesRepository.THEME_PREFERENCE_KEY to "Light "),
        )

        assertEquals(
            ThemePreference.Dark,
            DefaultThemePreferencesRepository(darkStore, dispatcher).themePreference.value,
        )
        assertEquals(
            ThemePreference.Light,
            DefaultThemePreferencesRepository(lightStore, dispatcher).themePreference.value,
        )
    }

    @Test
    fun `storage failure degrades cleanly without throwing`() = runTest {
        val brokenStore = FailingDevicePreferencesDataSource()
        val repository = DefaultThemePreferencesRepository(
            store = brokenStore,
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        assertEquals(ThemePreference.System, repository.themePreference.value)
        repository.setThemePreference(ThemePreference.Dark)
        assertEquals(ThemePreference.Dark, repository.themePreference.value)
    }
}

private class InMemoryDevicePreferencesDataSource(
    initial: Map<String, String> = emptyMap(),
) : DevicePreferencesDataSource {
    private val map = initial.toMutableMap()

    override fun getString(key: String): String? = map[key]

    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}

private class FailingDevicePreferencesDataSource : DevicePreferencesDataSource {
    override fun getString(key: String): String? = error("Simulated disk read failure")
    override fun putString(key: String, value: String?): Unit = error("Simulated disk write failure")
}
