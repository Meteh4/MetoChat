@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors

/**
 * The Profile tab colors are grouped by where a row opens, not by the row's icon. Keep the same
 * accent in the destination's tiles, selection controls and non-destructive status indicators.
 * Errors and destructive actions retain their meanings; Storage's breakdown uses blue shades.
 */
internal object ProfileSectionColors {
    val Account: Color = MetoSettingColors.Profile
    val Security: Color = MetoSettingColors.Privacy
    val App: Color = MetoSettingColors.Storage

    /** White on violet, dark ink on teal/blue: the selection mark stays visible in either theme. */
    fun onAccent(accent: Color): Color = if (accent == Account) Color.White else DarkOnAccent

    /** Vivid disc colors need more contrast when used as small text on a neutral surface. */
    @Composable
    @ReadOnlyComposable
    fun readableOnSurface(accent: Color): Color = readableOnSurface(accent, MaterialTheme.colorScheme.onSurface)

    /** Pure form for checking contrast in both themes without a Compose composition. */
    internal fun readableOnSurface(accent: Color, onSurface: Color): Color = lerp(accent, onSurface, TEXT_CONTRAST_MIX)

    /** The light theme's teal on a 10% tinted pill is the limiting case for small text. */
    private const val TEXT_CONTRAST_MIX = 0.55f

    /** Shared dark ink for selected blue and teal controls. */
    private val DarkOnAccent = Color(0xFF1B1B21)
}
