package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.metoly.metochat.core.designsystem.component.MetoGlassDefaults
import com.metoly.metochat.core.designsystem.component.MetoGlassIconButton
import com.metoly.metochat.core.designsystem.component.MetoGlassModalBottomSheet
import com.metoly.metochat.core.designsystem.component.MetoPrimaryButton
import com.metoly.metochat.core.designsystem.component.MetoSettingTile
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.decoration.LocalMetoBackdropState
import com.metoly.metochat.core.designsystem.decoration.metoBackdropSource
import com.metoly.metochat.core.designsystem.decoration.rememberMetoBackdropState
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.model.friend.ReportReason
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_avatar_close
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_block_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_block_dialog_body
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_block_dialog_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_remove_friend_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_remove_friend_dialog_body
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_remove_friend_dialog_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_details_counter
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_details_label
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_reason_harassment
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_reason_impersonation
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_reason_inappropriate
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_reason_other
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_reason_spam
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_send
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_sheet_subtitle
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_report_sheet_title
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unblock_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unblock_dialog_body
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_unblock_dialog_title
import com.metoly.metochat.feature.chat.impl.resources.chat_dialog_cancel
import com.metoly.metochat.feature.chat.impl.ui.component.ChatSheetHeader
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Asks before the relationship is changed (R-FB-7): block, unblock or part with a friend. */
@Composable
internal fun ContactConfirmDialog(
    dialog: ContactDialog,
    handle: String,
    isBusy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val texts = when (dialog) {
        ContactDialog.ConfirmBlock -> ConfirmTexts(
            icon = MetoIcons.Block,
            title = Res.string.chat_contact_block_dialog_title,
            body = Res.string.chat_contact_block_dialog_body,
            confirm = Res.string.chat_contact_block_confirm,
            isDestructive = true,
        )
        ContactDialog.ConfirmUnblock -> ConfirmTexts(
            icon = MetoIcons.Block,
            title = Res.string.chat_contact_unblock_dialog_title,
            body = Res.string.chat_contact_unblock_dialog_body,
            confirm = Res.string.chat_contact_unblock_confirm,
            isDestructive = false,
        )
        ContactDialog.ConfirmRemoveFriend -> ConfirmTexts(
            icon = MetoIcons.Remove,
            title = Res.string.chat_contact_remove_friend_dialog_title,
            body = Res.string.chat_contact_remove_friend_dialog_body,
            confirm = Res.string.chat_contact_remove_friend_confirm,
            isDestructive = true,
        )
        ContactDialog.ConfirmDeleteChat, ContactDialog.MuteDuration, ContactDialog.Report -> return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painter = painterResource(texts.icon), contentDescription = null) },
        title = { Text(stringResource(texts.title, handle)) },
        text = { Text(stringResource(texts.body, handle)) },
        confirmButton = {
            val colors = if (texts.isDestructive) {
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.textButtonColors()
            }
            TextButton(onClick = onConfirm, enabled = !isBusy, colors = colors) {
                Text(stringResource(texts.confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.chat_dialog_cancel)) }
        },
    )
}

private class ConfirmTexts(
    val icon: DrawableResource,
    val title: StringResource,
    val body: StringResource,
    val confirm: StringResource,
    val isDestructive: Boolean,
)

/**
 * The report in a glass sheet: why, as one choice of a list, and a few words more if the user
 * wants; Send once a reason is chosen. The sheet stays while the report goes out.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportUserSheet(
    handle: String,
    isBusy: Boolean,
    onSubmit: (ReportReason, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val isBusyState = rememberUpdatedState(isBusy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isBusyState.value || target != SheetValue.Hidden },
    )
    var reason by rememberSaveable { mutableStateOf<ReportReason?>(null) }
    val details = rememberTextFieldState()
    MetoGlassModalBottomSheet(
        onDismissRequest = { if (!isBusyState.value) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .widthIn(max = MetoSpacing.formMaxWidth)
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.sm),
        ) {
            ChatSheetHeader(
                title = stringResource(Res.string.chat_contact_report_sheet_title, handle),
                subtitle = stringResource(Res.string.chat_contact_report_sheet_subtitle),
            )
            ReportReason.entries.forEach { choice ->
                MetoSettingTile(
                    title = stringResource(choice.label()),
                    onClick = { reason = choice },
                    enabled = !isBusy,
                    selected = reason == choice,
                    role = Role.RadioButton,
                )
            }
            ReportDetailsField(details = details, enabled = !isBusy)
            MetoPrimaryButton(
                text = stringResource(Res.string.chat_contact_report_send),
                onClick = { reason?.let { onSubmit(it, details.text.toString()) } },
                enabled = reason != null && !isBusy,
                loading = isBusy,
                modifier = Modifier.padding(top = MetoSpacing.sm, bottom = MetoSpacing.lg),
            )
        }
    }
}

/** A few words more, optional, within the server's limit. */
@Composable
private fun ReportDetailsField(details: TextFieldState, enabled: Boolean) {
    MetoTextField(
        state = details,
        label = stringResource(Res.string.chat_contact_report_details_label),
        enabled = enabled,
        supportingText = stringResource(
            Res.string.chat_contact_report_details_counter,
            details.text.length,
            ReportReason.MAX_DETAILS_LENGTH,
        ),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        inputTransformation = remember { InputTransformation.maxLength(ReportReason.MAX_DETAILS_LENGTH) },
        lineLimits = TextFieldLineLimits.MultiLine(
            minHeightInLines = DETAILS_MIN_LINES,
            maxHeightInLines = DETAILS_MAX_LINES,
        ),
    )
}

private const val DETAILS_MIN_LINES = 2
private const val DETAILS_MAX_LINES = 4

private fun ReportReason.label(): StringResource = when (this) {
    ReportReason.Spam -> Res.string.chat_contact_report_reason_spam
    ReportReason.Harassment -> Res.string.chat_contact_report_reason_harassment
    ReportReason.Inappropriate -> Res.string.chat_contact_report_reason_inappropriate
    ReportReason.Impersonation -> Res.string.chat_contact_report_reason_impersonation
    ReportReason.Other -> Res.string.chat_contact_report_reason_other
}

/** The profile photo full screen over black, zoomable (R-VIEW-3); a tap outside it or the glass button closes it. */
@Composable
internal fun ContactAvatarViewer(url: String, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val backdrop = rememberMetoBackdropState()
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            // The photo is the backdrop of the glass button over it (R-COMP-42).
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .metoBackdropSource(backdrop)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    )
                    .zoomable(rememberZoomableState()),
            )
            CompositionLocalProvider(LocalMetoBackdropState provides backdrop) {
                MetoGlassIconButton(
                    onClick = onClose,
                    tint = MetoGlassDefaults.chromeTint,
                    modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(MetoSpacing.sm),
                ) {
                    Icon(
                        painter = painterResource(MetoIcons.Close),
                        contentDescription = stringResource(Res.string.chat_contact_avatar_close),
                    )
                }
            }
        }
    }
}
