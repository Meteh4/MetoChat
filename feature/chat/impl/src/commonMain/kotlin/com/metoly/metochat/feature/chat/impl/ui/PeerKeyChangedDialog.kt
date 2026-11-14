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
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_report_mismatch
import com.metoly.metochat.feature.chat.impl.resources.chat_e2ee_verify_scan
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_comparison_open
import org.jetbrains.compose.resources.stringResource

/**
 * A changed directory key is never accepted by the optional first-contact attestation. The old
 * pin stays in place until the full number from the other person's screen is entered or scanned;
 * the domain also checks that this is still the candidate displayed here before re-pinning.
 */
@Composable
internal fun PeerKeyChangedDialog(
    newSafetyNumber: String,
    isMismatch: Boolean,
    onAccept: (String) -> Unit,
    onDismiss: () -> Unit,
    onMismatch: () -> Unit,
    canScan: Boolean,
    onScan: () -> Unit,
    onOpenMlsComparisons: () -> Unit = {},
) {
    val peerNumber = rememberPeerNumber(newSafetyNumber)
    val confirm = {
        if (isCompletePeerNumber(newSafetyNumber, peerNumber)) onAccept(peerNumber.text.toString())
    }
    MetoAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.chat_e2ee_key_changed_title),
        body = stringResource(Res.string.chat_e2ee_key_changed_body),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_key_changed_accept),
            onClick = confirm,
            enabled = isCompletePeerNumber(newSafetyNumber, peerNumber),
        ),
        dismiss = MetoDialogAction(
            text = stringResource(Res.string.chat_e2ee_key_changed_later),
            onClick = onDismiss,
        ),
        alternatives = listOfNotNull(
            MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_report_mismatch),
                onClick = onMismatch,
            ),
            if (canScan) MetoDialogAction(
                text = stringResource(Res.string.chat_e2ee_verify_scan),
                onClick = onScan,
            ) else null,
            MetoDialogAction(
                text = stringResource(Res.string.chat_mls_comparison_open),
                onClick = onOpenMlsComparisons,
            ),
        ),
    ) {
        MetoSectionCaption(title = stringResource(Res.string.chat_e2ee_key_changed_caption))
        SafetyNumberBlock(newSafetyNumber)
        SafetyNumberQr(newSafetyNumber)
        PeerSafetyNumberField(
            state = peerNumber,
            safetyNumber = newSafetyNumber,
            isMismatch = isMismatch,
            onConfirm = confirm,
        )
    }
}
