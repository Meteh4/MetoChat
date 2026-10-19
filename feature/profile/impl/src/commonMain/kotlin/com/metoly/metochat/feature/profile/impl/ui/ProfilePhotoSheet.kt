@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_choose
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_remove
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_title
import org.jetbrains.compose.resources.stringResource

/**
 * What to do with the profile photo: choose a new one from the library, or remove the current
 * one, as two tiles (R-COMP-47) with the second in the error color. Opened only while there is a
 * photo; without one the picker opens right away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilePhotoSheet(onAction: (ProfileAction) -> Unit) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_photo_title),
                subtitle = stringResource(Res.string.profile_photo_subtitle),
            )
            MetoSettingTile(
                title = stringResource(Res.string.profile_photo_choose),
                onClick = { onAction(ProfileAction.ChoosePhotoClicked) },
                icon = MetoIcons.PhotoLibrary,
                tint = MetoSettingColors.Storage,
            )
            MetoSettingTile(
                title = stringResource(Res.string.profile_photo_remove),
                onClick = { onAction(ProfileAction.RemovePhotoClicked) },
                icon = MetoIcons.Delete,
                tint = colors.error,
                titleColor = colors.error,
            )
            Spacer(Modifier.height(MetoSpacing.lg))
        }
    }
}
