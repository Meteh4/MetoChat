@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.BioValidator
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_save
import com.metoly.metochat.feature.profile.impl.resources.profile_bio_counter
import com.metoly.metochat.feature.profile.impl.resources.profile_bio_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_bio_title
import com.metoly.metochat.feature.profile.impl.resources.profile_field_bio
import org.jetbrains.compose.resources.stringResource

/**
 * The bio in a glass sheet: one growing multi-line field with a character counter under it, and
 * Save once the text differs from what is stored. Clearing the text and saving removes the bio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileBioSheet(
    sheet: ProfileSheet.Bio,
    bio: String?,
    onAction: (ProfileAction) -> Unit,
) {
    val isSavingState = rememberUpdatedState(sheet.isSaving)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isSavingState.value || target != SheetValue.Hidden },
    )
    val bioState = rememberTextFieldState(bio.orEmpty())
    OnTextEdited(bioState) { onAction(ProfileAction.BioEdited) }
    val hasChanges by remember(bio) {
        derivedStateOf { BioValidator.normalize(bioState.text.toString()) != BioValidator.normalize(bio.orEmpty()) }
    }
    val canSave = hasChanges && !sheet.isSaving
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val save = {
        dismissKeyboard()
        onAction(ProfileAction.SaveBio(bioState.text.toString()))
    }

    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isSavingState.value) onAction(ProfileAction.SheetDismissed) },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                // A tap under the field puts the keyboard away: a multi-line field's Enter only adds
                // a line, and the sheet does not drag to dismiss.
                .tapToDismissKeyboardOn()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_bio_title),
                subtitle = stringResource(Res.string.profile_bio_subtitle),
            )
            MetoTextField(
                state = bioState,
                label = stringResource(Res.string.profile_field_bio),
                enabled = !sheet.isSaving,
                focusedColor = ProfileSectionColors.Account,
                focusedContentColor = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Account),
                errorText = sheet.error?.let { stringResource(bioErrorMessage()) },
                supportingText = stringResource(Res.string.profile_bio_counter, bioState.text.length, BioValidator.MAX_LENGTH),
                leadingIcon = MetoIcons.Notes,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Default,
                ),
                inputTransformation = BioInputTransformation,
                lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = BIO_MIN_LINES, maxHeightInLines = BIO_MAX_LINES),
            )
            MetoPrimaryButton(
                text = stringResource(Res.string.profile_action_save),
                onClick = save,
                enabled = canSave,
                loading = sheet.isSaving,
                modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.lg),
            )
        }
    }
}

private const val BIO_MIN_LINES = 3
private const val BIO_MAX_LINES = 5
private val BioInputTransformation: InputTransformation = InputTransformation.maxLength(BioValidator.MAX_LENGTH)
