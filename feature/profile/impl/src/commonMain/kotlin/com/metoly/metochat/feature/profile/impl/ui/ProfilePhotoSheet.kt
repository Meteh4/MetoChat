package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_choose
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_remove
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_photo_title
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * What to do with the profile photo: choose a new one from the library, or remove the current
 * one. Opened only while there is a photo — without one the picker opens right away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfilePhotoSheet(onAction: (ProfileAction) -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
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
            Column(modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)) {
                PhotoOptionRow(
                    icon = MetoIcons.PhotoLibrary,
                    text = stringResource(Res.string.profile_photo_choose),
                    color = MaterialTheme.colorScheme.onSurface,
                    onClick = { onAction(ProfileAction.ChoosePhotoClicked) },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                PhotoOptionRow(
                    icon = MetoIcons.Delete,
                    text = stringResource(Res.string.profile_photo_remove),
                    color = MaterialTheme.colorScheme.error,
                    onClick = { onAction(ProfileAction.RemovePhotoClicked) },
                )
            }
            Spacer(Modifier.height(MetoSpacing.lg))
        }
    }
}

@Composable
private fun PhotoOptionRow(icon: DrawableResource, text: String, color: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MetoSpacing.touchTarget + MetoSpacing.sm)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = MetoSpacing.md, vertical = MetoSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MetoSpacing.md),
    ) {
        Icon(painter = painterResource(icon), contentDescription = null, tint = color)
        Text(text = text, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}
