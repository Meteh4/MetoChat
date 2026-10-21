@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.settings

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.domain.settings.repository.ThemePreferencesRepository
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Persists [ThemePreference] in [DevicePreferencesDataSource] (`docs/adr/0035-theme-preference.md`).
 *
 * Design invariants:
 * - **Zero first-frame flash:** [state] reads the persisted value synchronously at construction so
 *   both cold launches and process-death restarts compose their very first frame with the exact
 *   theme the user chose — never briefly painting the system theme first.
 * - **Serialized, cancellation-safe durability:** [state] updates immediately on selection so the
 *   entire UI switches at once, while [writeMutex] serializes background flushes inside
 *   `NonCancellable + ioDispatcher` so rapid taps never invert write order and dismissing a screen
 *   or killing the process right after selection never drops the last choice.
 * - **Device-scoped, not account-scoped:** intentionally independent of `LocalDataOwner` (`R-OFF-6`)
 *   so signing out or switching accounts leaves the device's appearance intact.
 */
internal class DefaultThemePreferencesRepository(
    private val store: DevicePreferencesDataSource,
    private val ioDispatcher: CoroutineDispatcher,
) : ThemePreferencesRepository {

    private val log = Logger.withTag("ThemePreferences")
    private val writeMutex = Mutex()
    private val state = MutableStateFlow(readStoredTheme())

    override val themePreference: StateFlow<ThemePreference> = state.asStateFlow()

    override suspend fun setThemePreference(theme: ThemePreference) {
        state.value = theme
        writeMutex.withLock {
            withContext(NonCancellable + ioDispatcher) {
                suspendRunCatching {
                    // Persist the latest in-memory selection in case a newer call arrived while a
                    // previous flush held the lock.
                    store.putString(THEME_PREFERENCE_KEY, state.value.toWireValue())
                }.onFailure { error ->
                    log.w(error) { "Failed to persist theme preference" }
                }
            }
        }
    }

    private fun readStoredTheme(): ThemePreference {
        val raw = runCatching { store.getString(THEME_PREFERENCE_KEY) }
            .onFailure { error -> log.w(error) { "Failed to read stored theme preference" } }
            .getOrNull()
            ?: return ThemePreference.Default

        return ThemePreference.fromWireValueOrNull(raw) ?: run {
            log.w { "Ignoring unrecognized theme preference value '$raw'" }
            ThemePreference.Default
        }
    }

    internal companion object {
        internal const val THEME_PREFERENCE_KEY = "theme_preference"

        private const val WIRE_SYSTEM = "system"
        private const val WIRE_LIGHT = "light"
        private const val WIRE_DARK = "dark"

        internal fun ThemePreference.toWireValue(): String = when (this) {
            ThemePreference.System -> WIRE_SYSTEM
            ThemePreference.Light -> WIRE_LIGHT
            ThemePreference.Dark -> WIRE_DARK
        }

        internal fun ThemePreference.Companion.fromWireValueOrNull(raw: String): ThemePreference? =
            when (raw.trim().lowercase()) {
                WIRE_SYSTEM -> ThemePreference.System
                WIRE_LIGHT -> ThemePreference.Light
                WIRE_DARK -> ThemePreference.Dark
                else -> null
            }
    }
}
