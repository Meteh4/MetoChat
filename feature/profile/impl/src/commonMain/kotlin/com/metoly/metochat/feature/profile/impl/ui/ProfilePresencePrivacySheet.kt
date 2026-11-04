@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoRadioButton
import com.metoly.metochat.core.designsystem.component.MetoRadioButtonDefaults
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.haptics.rememberMetoHaptics
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.presence.PresenceVisibility
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_everyone
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_everyone_description
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_friends
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_friends_description
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_nobody
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_nobody_description
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_reciprocity_note
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_presence_privacy_title
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The sheet behind the Last seen & online row (ADR 0039): three radio tiles for
 * [PresenceVisibility.EVERYONE], [PresenceVisibility.FRIENDS], and [PresenceVisibility.NOBODY],
 * followed by a plain-language reciprocity and block notice.
 *
 * Selection updates immediately and stays open so the user sees the new setting reflected live;
 * server-side errors surface through a toast while snapping back to the confirmed value.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilePresencePrivacySheet(
    visibility: PresenceVisibility,
    onSelect: (PresenceVisibility) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    MetoGlassModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        ProfilePresencePrivacySheetContent(
            visibility = visibility,
            onSelect = onSelect,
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
internal fun ProfilePresencePrivacySheetContent(
    visibility: PresenceVisibility,
    onSelect: (PresenceVisibility) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberMetoHaptics()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        ProfileSheetHeader(
            title = stringResource(Res.string.profile_presence_privacy_title),
            subtitle = stringResource(Res.string.profile_presence_privacy_subtitle),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            PresenceVisibility.entries.forEach { option ->
                val isSelected = option == visibility
                MetoSettingTile(
                    title = stringResource(option.labelResource()),
                    icon = option.iconResource(),
                    tint = ProfileSectionColors.Security,
                    titleColor = if (isSelected) ProfileSectionColors.readableOnSurface(ProfileSectionColors.Security)
                        else MaterialTheme.colorScheme.onSurface,
                    supportingText = stringResource(option.descriptionResource()),
                    selected = isSelected,
                    selectedColor = ProfileSectionColors.Security,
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
                            colors = MetoRadioButtonDefaults.colors(
                                selectedColor = ProfileSectionColors.Security,
                                dotColor = ProfileSectionColors.onAccent(ProfileSectionColors.Security),
                            ),
                        )
                    },
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.xs, vertical = MetoSpacing.xxs),
            horizontalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                painter = painterResource(MetoIcons.Lock),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp).size(16.dp),
            )
            Text(
                text = stringResource(Res.string.profile_presence_privacy_reciprocity_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(MetoSpacing.lg))
    }
}

internal fun PresenceVisibility.labelResource(): StringResource = when (this) {
    PresenceVisibility.EVERYONE -> Res.string.profile_presence_privacy_everyone
    PresenceVisibility.FRIENDS -> Res.string.profile_presence_privacy_friends
    PresenceVisibility.NOBODY -> Res.string.profile_presence_privacy_nobody
}

internal fun PresenceVisibility.descriptionResource(): StringResource = when (this) {
    PresenceVisibility.EVERYONE -> Res.string.profile_presence_privacy_everyone_description
    PresenceVisibility.FRIENDS -> Res.string.profile_presence_privacy_friends_description
    PresenceVisibility.NOBODY -> Res.string.profile_presence_privacy_nobody_description
}

internal fun PresenceVisibility.iconResource(): DrawableResource = when (this) {
    PresenceVisibility.EVERYONE -> MetoIcons.Visibility
    PresenceVisibility.FRIENDS -> MetoIcons.Groups
    PresenceVisibility.NOBODY -> MetoIcons.VisibilityOff
}
