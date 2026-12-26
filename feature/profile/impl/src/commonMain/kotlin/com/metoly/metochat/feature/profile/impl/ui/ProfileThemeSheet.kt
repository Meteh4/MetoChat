@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButtonDefaults
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.LocalThemeTransitionController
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

private val RadioIndicatorHalfSize = 10.dp

/**
 * The theme preference glass sheet (`docs/adr/0035-theme-preference.md`).
 *
 * Stays open when the user taps an option so the entire app eclipses outward from the user's
 * fingertip across both this glass sheet and the underlying screen simultaneously.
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
                ThemeOptionTile(
                    option = option,
                    isSelected = theme == option,
                    onSelect = onSelect,
                )
            }
        }
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

@Composable
private fun ThemeOptionTile(
    option: ThemePreference,
    isSelected: Boolean,
    onSelect: (ThemePreference) -> Unit,
) {
    val haptics = rememberMetoHaptics()
    val themeTransition = LocalThemeTransitionController.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var tileOriginOnScreen by remember { mutableStateOf(Offset.Unspecified) }
    var tileSize by remember { mutableStateOf(IntSize.Zero) }
    var lastPressLocalOffset by remember { mutableStateOf(Offset.Unspecified) }

    MetoSettingTile(
        title = stringResource(option.labelResource()),
        icon = option.iconResource(),
        tint = ProfileSectionColors.App,
        titleColor = if (isSelected) ProfileSectionColors.readableOnSurface(ProfileSectionColors.App)
            else MaterialTheme.colorScheme.onSurface,
        supportingText = stringResource(option.descriptionResource()),
        selected = isSelected,
        selectedColor = ProfileSectionColors.App,
        role = Role.RadioButton,
        modifier = Modifier
            .onGloballyPositioned { coordinates ->
                if (coordinates.isAttached) {
                    tileOriginOnScreen = coordinates.positionOnScreen()
                    tileSize = coordinates.size
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(
                        requireUnconsumed = false,
                        pass = PointerEventPass.Initial,
                    )
                    lastPressLocalOffset = down.position
                }
            },
        onClick = {
            if (!isSelected) {
                val origin = resolveTileTapOrigin(
                    tileOriginOnScreen = tileOriginOnScreen,
                    tileSize = tileSize,
                    lastPressLocalOffset = lastPressLocalOffset,
                    radioInsetPx = with(density) { (MetoSpacing.md + RadioIndicatorHalfSize).toPx() },
                    layoutDirection = layoutDirection,
                )
                lastPressLocalOffset = Offset.Unspecified
                haptics.selectionChanged()
                themeTransition?.dispatchThemeSelection(origin) { onSelect(option) }
                    ?: onSelect(option)
            }
        },
        trailing = {
            MetoRadioButton(
                selected = isSelected,
                onClick = null,
                colors = MetoRadioButtonDefaults.colors(
                    selectedColor = ProfileSectionColors.App,
                    dotColor = ProfileSectionColors.onAccent(ProfileSectionColors.App),
                ),
            )
        },
    )
}

internal fun resolveTileTapOrigin(
    tileOriginOnScreen: Offset,
    tileSize: IntSize,
    lastPressLocalOffset: Offset,
    radioInsetPx: Float,
    layoutDirection: LayoutDirection = LayoutDirection.Ltr,
): Offset? {
    if (tileOriginOnScreen == Offset.Unspecified) return null
    val localOrigin = if (lastPressLocalOffset != Offset.Unspecified) {
        lastPressLocalOffset
    } else {
        val width = tileSize.width.toFloat()
        val radioX = if (layoutDirection == LayoutDirection.Rtl) {
            radioInsetPx.coerceIn(0f, width)
        } else {
            (width - radioInsetPx).coerceIn(0f, width)
        }
        Offset(x = radioX, y = tileSize.height / 2f)
    }
    return tileOriginOnScreen + localOrigin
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
