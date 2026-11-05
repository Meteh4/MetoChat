@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.ui.avatar.MetoAvatarViewer
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_contact_avatar_close
import com.metoly.metochat.feature.chat.impl.ui.component.actions.ChatDeletionDialog
import org.jetbrains.compose.resources.stringResource

/** The dialog or sheet that is open, if any, and the photo full screen. */
@Composable
internal fun ContactInfoOverlays(state: ContactInfoUi, onAction: (ContactInfoAction) -> Unit) {
    val handle = state.profile?.handle.orEmpty()
    val dismiss = { onAction(ContactInfoAction.DismissDialog) }
    when (val dialog = state.dialog) {
        ContactDialog.ConfirmDeleteChat -> ChatDeletionDialog(
            peerName = state.profile?.title ?: handle,
            isDeleting = state.busy == ContactBusy.DeleteChat,
            onConfirm = { onAction(ContactInfoAction.Confirm) },
            onDismiss = dismiss,
        )
        ContactDialog.Report -> ReportUserSheet(
            handle = handle,
            isBusy = state.busy == ContactBusy.Report,
            onSubmit = { reason, details -> onAction(ContactInfoAction.SubmitReport(reason, details)) },
            onDismiss = dismiss,
        )
        ContactDialog.ConfirmBlock, ContactDialog.ConfirmUnblock, ContactDialog.ConfirmRemoveFriend ->
            ContactConfirmDialog(
                dialog = dialog,
                handle = handle,
                isBusy = state.busy != null,
                onConfirm = { onAction(ContactInfoAction.Confirm) },
                onDismiss = dismiss,
            )
        null -> Unit
    }
    val avatarUrl = state.profile?.avatarUrl
    if (state.isAvatarOpen && avatarUrl != null) {
        MetoAvatarViewer(
            url = avatarUrl,
            closeContentDescription = stringResource(Res.string.chat_contact_avatar_close),
            onClose = { onAction(ContactInfoAction.CloseAvatar) },
        )
    }
}
