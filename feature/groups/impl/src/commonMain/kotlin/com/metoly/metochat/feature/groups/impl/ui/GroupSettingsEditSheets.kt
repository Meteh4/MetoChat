@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.groups.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.component.MetoToastState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.feature.groups.impl.resources.Res
import com.metoly.metochat.feature.groups.impl.resources.groups_action_save
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name
import com.metoly.metochat.feature.groups.impl.resources.groups_group_name_hint
import com.metoly.metochat.feature.groups.impl.resources.groups_name_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_choose
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_remove
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_subtitle
import com.metoly.metochat.feature.groups.impl.resources.groups_photo_title
import com.metoly.metochat.feature.groups.impl.resources.groups_tile_name
import org.jetbrains.compose.resources.stringResource

/**
 * What to do with the group photo: a new one from the library, or none at all. Opened only while
 * there is a photo — without one the pencil opens the library right away. Choosing closes this
 * sheet before the picker shows, so the picked photo lands on the overview.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupPhotoSheet(
    dialog: GroupDialogUi.Manage,
    onAction: (GroupsAction) -> Unit,
    onPickGroupPhoto: () -> Unit,
) {
    val sheetState = rememberMetoModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = MaterialTheme.colorScheme
    MetoGlassModalBottomSheet(
        onDismissRequest = { onAction(GroupsAction.CloseSettingsPage) },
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
            GroupSheetHeader(
                title = stringResource(Res.string.groups_photo_title),
                subtitle = stringResource(Res.string.groups_photo_subtitle),
            )
            MetoSettingTile(
                title = stringResource(Res.string.groups_photo_choose),
                onClick = {
                    onAction(GroupsAction.CloseSettingsPage)
                    onPickGroupPhoto()
                },
                icon = MetoIcons.PhotoLibrary,
                tint = MetoSettingColors.Storage,
                enabled = !dialog.isBusy,
            )
            MetoSettingTile(
                title = stringResource(Res.string.groups_photo_remove),
                onClick = { onAction(GroupsAction.RemoveGroupPhoto) },
                icon = MetoIcons.Delete,
                tint = colors.error,
                titleColor = colors.error,
                enabled = !dialog.isBusy,
            )
            Spacer(Modifier.height(MetoSpacing.lg))
        }
    }
}

/**
 * The group's name in a glass sheet of its own. The text is the sheet's (it starts from the name
 * as stored); Save is offered once it differs and is not blank, the keyboard's Done saves too, and
 * the sheet cannot be dismissed while the save is on its way. The view model closes it when the
 * name is saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupNameSheet(
    dialog: GroupDialogUi.Manage,
    toastState: MetoToastState,
    onAction: (GroupsAction) -> Unit,
) {
    val isSavingState = rememberUpdatedState(dialog.isSavingTitle)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isSavingState.value || target != SheetValue.Hidden },
    )
    val nameState = rememberTextFieldState(dialog.title)
    val hasChanges by remember(dialog.title) {
        derivedStateOf {
            val draft = nameState.text.toString().trim()
            draft.isNotEmpty() && draft != dialog.title
        }
    }
    val canSave = hasChanges && !dialog.isSavingTitle
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val save = {
        dismissKeyboard()
        onAction(GroupsAction.SaveTitle(nameState.text.toString()))
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isSavingState.value) onAction(GroupsAction.CloseSettingsPage) },
        sheetState = sheetState,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = MetoSpacing.lg),
                verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
            ) {
                GroupSheetHeader(
                    title = stringResource(Res.string.groups_tile_name),
                    subtitle = stringResource(Res.string.groups_name_subtitle),
                )
                MetoTextField(
                    state = nameState,
                    label = stringResource(Res.string.groups_group_name),
                    supportingText = stringResource(Res.string.groups_group_name_hint),
                    enabled = !dialog.isSavingTitle,
                    leadingIcon = MetoIcons.Groups,
                    keyboardOptions = GroupNameKeyboardOptions,
                    onKeyboardAction = { if (canSave) save() else dismissKeyboard() },
                    inputTransformation = GroupNameInputTransformation,
                )
                MetoPrimaryButton(
                    text = stringResource(Res.string.groups_action_save),
                    onClick = save,
                    enabled = canSave,
                    loading = dialog.isSavingTitle,
                    modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.lg),
                )
            }
            GroupSheetToast(toastState)
        }
    }
}
