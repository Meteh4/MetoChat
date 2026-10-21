@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.settings.ThemePreference
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_dark
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_dark_description
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_light
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_light_description
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_system
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_system_description
import com.metoly.metochat.feature.profile.impl.resources.profile_theme_title
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The theme preference glass sheet (`docs/adr/0035-theme-preference.md`).
 *
 * Stays open when the user taps an option so the entire app re-renders live underneath the blurred
 * glass surface; the user sees the new palette immediately and dismisses when satisfied.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileThemeSheet(
    theme: ThemePreference,
    onAction: (ProfileAction) -> Unit,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        ProfileThemeSheetContent(
            theme = theme,
            onSelect = { selected -> onAction(ProfileAction.ThemeSelected(selected)) },
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
        )
    }
}

@Composable
internal fun ProfileThemeSheetContent(
    theme: ThemePreference,
    onSelect: (ThemePreference) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
    ) {
        ProfileSheetHeader(
            title = stringResource(Res.string.profile_theme_title),
            subtitle = stringResource(Res.string.profile_theme_subtitle),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ThemePreference.entries.forEach { option ->
                val isSelected = theme == option
                MetoSettingTile(
                    title = stringResource(option.labelResource()),
                    icon = option.iconResource(),
                    tint = MetoSettingColors.Appearance,
                    supportingText = stringResource(option.descriptionResource()),
                    selected = isSelected,
                    role = Role.RadioButton,
                    onClick = {
                        if (!isSelected) {
                            haptics.selectionChanged()
                            onSelect(option)
                        }
                    },
                    trailing = {
                        MetoRadioButton(
                            selected = isSelected,
                            onClick = null,
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

internal fun ThemePreference.labelResource(): StringResource = when (this) {
    ThemePreference.System -> Res.string.profile_theme_system
    ThemePreference.Light -> Res.string.profile_theme_light
    ThemePreference.Dark -> Res.string.profile_theme_dark
}

internal fun ThemePreference.descriptionResource(): StringResource = when (this) {
    ThemePreference.System -> Res.string.profile_theme_system_description
    ThemePreference.Light -> Res.string.profile_theme_light_description
    ThemePreference.Dark -> Res.string.profile_theme_dark_description
}

internal fun ThemePreference.iconResource(): DrawableResource = when (this) {
    ThemePreference.System -> MetoIcons.Contrast
    ThemePreference.Light -> MetoIcons.LightMode
    ThemePreference.Dark -> MetoIcons.DarkMode
}
