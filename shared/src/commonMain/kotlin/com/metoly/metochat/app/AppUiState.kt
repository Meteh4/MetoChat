@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import com.metoly.metochat.core.model.settings.ThemePreference
import kotlinx.serialization.Serializable

/** Root shell state shared by loading, auth, and main navigation graphs. */
@Immutable
@Serializable
internal data class AppUiState(
    val root: RootState,
    val theme: ThemePreference = ThemePreference.Default,
)

/**
 * Window-level override passed to native system chrome (`null` means follow the OS trait
 * collection without locking `isSystemInDarkTheme()`).
 */
internal val ThemePreference.darkThemeOverride: Boolean?
    get() = when (this) {
        ThemePreference.System -> null
        ThemePreference.Light -> false
        ThemePreference.Dark -> true
    }

/** Resolves whether `MetoChatTheme` should paint dark surfaces given [systemDark]. */
internal fun ThemePreference.resolveDarkTheme(systemDark: Boolean): Boolean =
    darkThemeOverride ?: systemDark

@Composable
internal fun ThemePreference.isDarkTheme(): Boolean =
    resolveDarkTheme(systemDark = isSystemInDarkTheme())
