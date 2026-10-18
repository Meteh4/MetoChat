@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.contact

import androidx.compose.runtime.Composable
import com.metoly.metochat.feature.chat.impl.ui.component.actions.ChatDeletionDialog
import com.metoly.metochat.feature.chat.impl.ui.component.actions.MuteConversationDialog

/** The dialog or sheet that is open, if any, and the photo full screen. */
@Composable
internal fun ContactInfoOverlays(state: ContactInfoUi, onAction: (ContactInfoAction) -> Unit) {
    val handle = state.profile?.handle.orEmpty()
    val dismiss = { onAction(ContactInfoAction.DismissDialog) }
    when (val dialog = state.dialog) {
        ContactDialog.MuteDuration -> MuteConversationDialog(
            onSelect = { duration -> onAction(ContactInfoAction.MuteFor(duration)) },
            onDismiss = dismiss,
        )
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
        ContactAvatarViewer(url = avatarUrl, onClose = { onAction(ContactInfoAction.CloseAvatar) })
    }
}
