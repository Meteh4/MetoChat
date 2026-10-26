@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_accept
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_body
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_later
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_key_changed_title
import org.jetbrains.compose.resources.stringResource

/**
 * The peer published a new device key — they reinstalled MetoChat, or restored a backup of a
 * different key (ADR 0048 §2.2) — and this chat still pins the retired one, so nothing they send
 * opens and nothing sent reaches them.
 *
 * The dialog is the moment that becomes visible: it shows the number the **new** key produces, asks
 * the user to read it off the peer's screen, and pins it only when they say the two match. A number
 * taken on the server's word would undo the pin the chat is built on, so the safe answer ("Not now")
 * leaves the chat sealed instead of silently trusting a key nobody compared.
 */
@Composable
internal fun PeerKeyChangedDialog(
    newSafetyNumber: String,
    onAccept: () -> Unit,
    onDismiss: () -> Unit,
) {
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_e2ee_key_changed_title),
        body = stringResource(Res.string.chat_e2ee_key_changed_body),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_key_changed_accept),
            onClick = onAccept,
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_key_changed_later),
            onClick = onDismiss,
        ),
    ) {
        MetoSectionCaption(title = stringResource(Res.string.chat_e2ee_key_changed_caption))
        SafetyNumberBlock(safetyNumber = newSafetyNumber)
        // The same number as a code: the peer's device shows it too, so the two screens can be
        // compared by pointing one at the other instead of reading thirty-two characters aloud.
        SafetyNumberQr(safetyNumber = newSafetyNumber)
    }
}
