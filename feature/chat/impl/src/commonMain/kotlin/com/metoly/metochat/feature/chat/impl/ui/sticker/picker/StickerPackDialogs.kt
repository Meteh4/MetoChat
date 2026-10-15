package com.metoly.metochat.feature.chat.impl.ui.sticker.picker

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_cancel
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_create
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_delete
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_delete_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_name
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_rename
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_rename_save
import com.metoly.metochat.feature.chat.impl.resources.chat_sticker_pack_save
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the name dialog is for: a new pack, or a new name for [PackNameRequest.Rename.pack]. */
internal sealed interface PackNameRequest {
    data object Create : PackNameRequest

    data class Rename(val packId: String, val currentName: String) : PackNameRequest
}

/**
 * Names a pack, new or existing. The field is the app's own and stops at the server's limit;
 * the primary action waits until something is typed, and Done on the keyboard is that action.
 */
@Composable
internal fun PackNameDialog(request: PackNameRequest, onDismiss: () -> Unit, onConfirm: (name: String) -> Unit) {
    val initial = (request as? PackNameRequest.Rename)?.currentName.orEmpty()
    val nameState = rememberTextFieldState(initial)
    val canConfirm by remember(nameState) {
        derivedStateOf {
            val trimmed = nameState.text.trim()
            trimmed.isNotEmpty() && trimmed.toString() != initial
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val confirm = { if (canConfirm) onConfirm(nameState.text.trim().toString()) }
    val isRename = request is PackNameRequest.Rename
    val titleRes = if (isRename) Res.string.chat_sticker_pack_rename else Res.string.chat_sticker_pack_create
    val confirmRes = if (isRename) Res.string.chat_sticker_pack_rename_save else Res.string.chat_sticker_pack_save
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                painter = painterResource(if (isRename) MetoIcons.Edit else MetoIcons.Collections),
                contentDescription = null,
            )
        },
        title = { Text(stringResource(titleRes)) },
        text = {
            MetoTextField(
                state = nameState,
                label = stringResource(Res.string.chat_sticker_pack_name),
                modifier = Modifier.focusRequester(focus),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = { confirm() },
                inputTransformation = PackNameInputTransformation,
            )
        },
        confirmButton = {
            TextButton(onClick = confirm, enabled = canConfirm) { Text(stringResource(confirmRes)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.chat_sticker_cancel)) }
        },
    )
}

/** Asks before a pack and everything in it goes, here and in the backup (R-FB-7). */
@Composable
internal fun DeletePackDialog(packName: String, onDismiss: () -> Unit, onDelete: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(MetoIcons.Delete), contentDescription = null) },
        title = { Text(stringResource(Res.string.chat_sticker_pack_delete)) },
        text = { Text(stringResource(Res.string.chat_sticker_pack_delete_confirm, packName)) },
        confirmButton = {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(stringResource(Res.string.chat_sticker_pack_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.chat_sticker_cancel)) }
        },
    )
}

/** The repository's limit for a pack name; the field stops there instead of failing later. */
private const val MAX_PACK_NAME_LENGTH = 40
private val PackNameInputTransformation: InputTransformation = InputTransformation.maxLength(MAX_PACK_NAME_LENGTH)
