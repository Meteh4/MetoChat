@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.keyboard.rememberKeyboardDismisser
import com.metoly.metochat.core.designsystem.keyboard.tapToDismissKeyboardOn
import com.metoly.metochat.core.designsystem.component.rememberMetoModalBottomSheetState
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.PersonNameValidator
import com.metoly.metochat.core.domain.validation.UsernameValidator
import com.metoly.metochat.core.ui.effect.OnTextEdited
import com.metoly.metochat.feature.profile.impl.resources.Res
import com.metoly.metochat.feature.profile.impl.resources.profile_action_save
import com.metoly.metochat.feature.profile.impl.resources.profile_details_subtitle
import com.metoly.metochat.feature.profile.impl.resources.profile_details_title
import com.metoly.metochat.feature.profile.impl.resources.profile_field_first_name
import com.metoly.metochat.feature.profile.impl.resources.profile_field_last_name
import com.metoly.metochat.feature.profile.impl.resources.profile_field_last_name_hint
import com.metoly.metochat.feature.profile.impl.resources.profile_field_username
import com.metoly.metochat.feature.profile.impl.resources.profile_field_username_hint
import com.metoly.metochat.feature.profile.impl.resources.profile_username_available
import com.metoly.metochat.feature.profile.impl.resources.profile_username_checking
import com.metoly.metochat.feature.profile.impl.resources.profile_username_taken
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * First name, last name and username in a glass sheet. The text is the sheet's (it starts from
 * the profile as it is); the view model decides about it on save and answers per field, and
 * looks the username up while it is typed. Save is offered only once something changed, and the
 * sheet cannot be dismissed while a save is on its way (R-UI: the answer must land somewhere).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileDetailsSheet(
    sheet: ProfileSheet.Details,
    firstName: String?,
    lastName: String?,
    username: String?,
    onAction: (ProfileAction) -> Unit,
) {
    val isSavingState = rememberUpdatedState(sheet.isSaving)
    val sheetState = rememberMetoModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isSavingState.value || target != SheetValue.Hidden },
    )
    val firstNameState = rememberTextFieldState(firstName.orEmpty())
    val lastNameState = rememberTextFieldState(lastName.orEmpty())
    val usernameState = rememberTextFieldState(username.orEmpty())
    OnTextEdited(firstNameState) { onAction(ProfileAction.FirstNameEdited) }
    OnTextEdited(lastNameState) { onAction(ProfileAction.LastNameEdited) }
    OnTextEdited(usernameState) { onAction(ProfileAction.UsernameEdited(usernameState.text.toString())) }

    val hasChanges by remember(firstName, lastName, username) {
        derivedStateOf {
            PersonNameValidator.normalize(firstNameState.text.toString()) != firstName.orEmpty() ||
                PersonNameValidator.normalize(lastNameState.text.toString()) != lastName.orEmpty() ||
                UsernameValidator.normalize(usernameState.text.toString()) != username.orEmpty()
        }
    }
    val canSave = hasChanges && !sheet.isSaving && sheet.usernameAvailability != UsernameAvailabilityUi.Taken
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val dismissKeyboard = rememberKeyboardDismisser()
    val accountFieldFocus = ProfileSectionColors.readableOnSurface(ProfileSectionColors.Account)
    val save = {
        dismissKeyboard()
        onAction(
            ProfileAction.SaveDetails(
                firstName = firstNameState.text.toString(),
                lastName = lastNameState.text.toString(),
                username = usernameState.text.toString(),
            ),
        )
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
                // A tap under the fields puts the keyboard away (the sheet does not drag to do it).
                .tapToDismissKeyboardOn()
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ProfileSheetHeader(
                title = stringResource(Res.string.profile_details_title),
                subtitle = stringResource(Res.string.profile_details_subtitle),
            )
            MetoTextField(
                state = firstNameState,
                label = stringResource(Res.string.profile_field_first_name),
                enabled = !sheet.isSaving,
                focusedColor = ProfileSectionColors.Account,
                focusedContentColor = accountFieldFocus,
                errorText = sheet.firstNameError?.let { stringResource(it.firstNameMessage()) },
                leadingIcon = MetoIcons.Person,
                contentType = ContentType.PersonFirstName,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
                inputTransformation = NameInputTransformation,
            )
            MetoTextField(
                state = lastNameState,
                label = stringResource(Res.string.profile_field_last_name),
                enabled = !sheet.isSaving,
                focusedColor = ProfileSectionColors.Account,
                focusedContentColor = accountFieldFocus,
                errorText = sheet.lastNameError?.let { stringResource(it.lastNameMessage()) },
                supportingText = stringResource(Res.string.profile_field_last_name_hint),
                leadingIcon = MetoIcons.Person,
                contentType = ContentType.PersonLastName,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
                onKeyboardAction = { focusManager.moveFocus(FocusDirection.Down) },
                inputTransformation = NameInputTransformation,
            )
            MetoTextField(
                state = usernameState,
                label = stringResource(Res.string.profile_field_username),
                enabled = !sheet.isSaving,
                focusedColor = ProfileSectionColors.Account,
                focusedContentColor = accountFieldFocus,
                errorText = sheet.usernameError?.let { stringResource(it.usernameMessage()) },
                supportingText = sheet.usernameAvailability.supportingText(),
                leadingIcon = MetoIcons.AlternateEmail,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                onKeyboardAction = { if (canSave) save() else dismissKeyboard() },
                inputTransformation = UsernameInputTransformation,
                trailingIcon = { UsernameAvailabilityBadge(sheet.usernameAvailability) },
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

@Composable
private fun UsernameAvailabilityUi.supportingText(): String = when (this) {
    UsernameAvailabilityUi.Unknown -> stringResource(Res.string.profile_field_username_hint)
    UsernameAvailabilityUi.Checking -> stringResource(Res.string.profile_username_checking)
    UsernameAvailabilityUi.Available -> stringResource(Res.string.profile_username_available)
    UsernameAvailabilityUi.Taken -> stringResource(Res.string.profile_username_taken)
}

/** What the server said about the typed handle, at the end of the field; nothing while unknown. */
@Composable
private fun UsernameAvailabilityBadge(availability: UsernameAvailabilityUi) {
    when (availability) {
        UsernameAvailabilityUi.Unknown -> Unit
        UsernameAvailabilityUi.Checking -> CircularProgressIndicator(
            modifier = Modifier.size(MetoSpacing.lg),
            strokeWidth = MetoSpacing.xxs,
            color = ProfileSectionColors.Account,
        )
        UsernameAvailabilityUi.Available -> Icon(
            painter = painterResource(MetoIcons.Check),
            contentDescription = stringResource(Res.string.profile_username_available),
            tint = ProfileSectionColors.Account,
        )
        UsernameAvailabilityUi.Taken -> Icon(
            painter = painterResource(MetoIcons.Close),
            contentDescription = stringResource(Res.string.profile_username_taken),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

private val NameInputTransformation: InputTransformation = InputTransformation.maxLength(PersonNameValidator.MAX_LENGTH)

/**
 * A username is typed as it is stored: lower-case letters, digits and underscores, at most
 * [UsernameValidator.MAX_LENGTH] of them. Whatever else arrives — capitals, spaces, an "@", a
 * pasted address — is lower-cased or dropped on the spot, wherever in the text it landed, and the
 * cursor stays after the characters kept before it.
 */
private val UsernameInputTransformation: InputTransformation = InputTransformation {
    val original = asCharSequence().toString()
    val cursor = selection.end
    val kept = StringBuilder(original.length)
    var keptBeforeCursor = 0
    original.forEachIndexed { index, char ->
        val lower = char.lowercaseChar()
        if (lower in 'a'..'z' || lower in '0'..'9' || lower == '_') {
            kept.append(lower)
            if (index < cursor) keptBeforeCursor++
        }
    }
    if (kept.length != original.length || kept.toString() != original) {
        replace(0, length, kept)
        selection = TextRange(keptBeforeCursor)
    }
}.then(InputTransformation.maxLength(UsernameValidator.MAX_LENGTH))
