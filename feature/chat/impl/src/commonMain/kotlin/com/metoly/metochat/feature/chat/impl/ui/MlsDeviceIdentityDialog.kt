@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.metoly.metochat.core.common.qr.QrCodeEncoder
import com.metoly.metochat.core.designsystem.component.MetoAlertDialog
import com.metoly.metochat.core.designsystem.component.MetoDialogAction
import com.metoly.metochat.core.designsystem.component.MetoGlassSurface
import com.metoly.metochat.core.designsystem.component.MetoSectionCaption
import com.metoly.metochat.core.designsystem.component.MetoTextField
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.ui.qrcode.MetoQrCode
import com.metoly.metochat.feature.chat.impl.resources.Res
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_checked
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_close
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_code
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_confirm
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_current
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_device_label
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_enter
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_hint
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_loading
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_progress
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_qr_a11y
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_qr_caption
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_revoke
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_scan
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_device_sync_button
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_device_sync_note
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_epoch_update_button
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_epoch_update_note
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_epoch_retry_button
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_epoch_retry_note
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_select
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_title
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_unchecked
import com.metoly.metochat.feature.chat.impl.resources.chat_mls_identity_wrong
import org.jetbrains.compose.resources.stringResource

/** Every row is a DIFFERENT signer, including another installation of the same account.
 * The peer's expected code is deliberately NOT displayed next to the entry field: copying it
 * out of this dialog would let a server-substituted first contact look independently checked.
 * The user must instead read the code directly off THAT installation over a trusted channel.
 * A comparison is only one input: every other signer must be checked and the live native/relay
 * policy must pass again before any new message is prepared or a ciphertext is retried. */
@Composable
internal fun MlsDeviceIdentityDialog(
    state: ChatUiState, onAction: (ChatAction) -> Unit,
    onScan: (userId: String, deviceId: String) -> Unit,
) {
    val selected = state.mlsDeviceIdentities.firstOrNull { identity ->
        identity.userId == state.selectedMlsIdentityUserId &&
            identity.deviceId == state.selectedMlsIdentityDeviceId
    }
    val entered = key(selected?.userId, selected?.deviceId, selected?.independentlyChecked) {
        rememberTextFieldState()
    }
    val digits by remember(entered) {
        derivedStateOf { entered.text.count { it in '0'..'9' } }
    }
    val canCompare = selected != null && !selected.isCurrentInstallation &&
        !state.isMlsIdentityLoading && digits == 40
    val compare = {
        if (canCompare && selected != null) onAction(ChatAction.CompareMlsIdentityDevice(
            selected.userId, selected.deviceId, entered.text.toString()))
    }
    MetoAlertDialog(
        onDismissRequest = { onAction(ChatAction.DismissMlsIdentityDialog) },
        title = stringResource(Res.string.chat_mls_identity_title),
        body = stringResource(Res.string.chat_mls_identity_hint),
        icon = MetoIcons.Lock,
        tint = MetoSettingColors.Privacy,
        confirm = selected?.takeUnless(MlsDeviceIdentityUi::isCurrentInstallation)?.let {
            MetoDialogAction(text = stringResource(Res.string.chat_mls_identity_confirm),
                onClick = compare, enabled = canCompare, loading = state.isMlsIdentityLoading)
        },
        alternatives = listOfNotNull(
            MetoDialogAction(text = stringResource(Res.string.chat_mls_device_sync_button),
                onClick = { onAction(ChatAction.SyncMlsDevices) },
                enabled = !state.isMlsIdentityLoading &&
                    state.mlsDeviceIdentities.any(MlsDeviceIdentityUi::isCurrentInstallation),
                loading = state.isMlsIdentityLoading),
            MetoDialogAction(text = stringResource(if (state.mlsDeviceIdentities.isEmpty())
                Res.string.chat_mls_epoch_retry_button else Res.string.chat_mls_epoch_update_button),
                onClick = { onAction(ChatAction.RotateMlsEpoch) },
                enabled = !state.isMlsIdentityLoading &&
                    (state.mlsDeviceIdentities.isEmpty() ||
                        state.mlsDeviceIdentities.any(MlsDeviceIdentityUi::isCurrentInstallation)),
                loading = state.isMlsIdentityLoading),
            selected?.takeIf { !it.isCurrentInstallation && state.canScanMlsIdentity }?.let { device ->
                MetoDialogAction(text = stringResource(Res.string.chat_mls_identity_scan),
                    onClick = { onScan(device.userId, device.deviceId) },
                    loading = state.isMlsIdentityLoading)
            },
            selected?.takeIf(MlsDeviceIdentityUi::independentlyChecked)?.let { device ->
                MetoDialogAction(text = stringResource(Res.string.chat_mls_identity_revoke),
                    onClick = { onAction(ChatAction.RevokeMlsIdentityDevice(device.userId, device.deviceId)) },
                    loading = state.isMlsIdentityLoading, isDestructive = true)
            },
        ),
        dismiss = MetoDialogAction(text = stringResource(Res.string.chat_mls_identity_close),
            onClick = { onAction(ChatAction.DismissMlsIdentityDialog) }),
    ) {
        Text(stringResource(Res.string.chat_mls_device_sync_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(if (state.mlsDeviceIdentities.isEmpty() && !state.isMlsIdentityLoading)
            Res.string.chat_mls_epoch_retry_note else Res.string.chat_mls_epoch_update_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state.isMlsIdentityLoading && state.mlsDeviceIdentities.isEmpty()) {
            Text(stringResource(Res.string.chat_mls_identity_loading))
        }
        if (!state.isMlsIdentityLoading && selected == null && state.mlsDeviceIdentities.isNotEmpty()) {
            Text(stringResource(Res.string.chat_mls_identity_select))
        }
        state.mlsDeviceIdentities.forEach { identity ->
            val status = stringResource(when {
                identity.isCurrentInstallation -> Res.string.chat_mls_identity_current
                identity.independentlyChecked -> Res.string.chat_mls_identity_checked
                else -> Res.string.chat_mls_identity_unchecked
            })
            MetoGlassSurface(
                modifier = Modifier.fillMaxWidth().clickable(
                    enabled = !state.isMlsIdentityLoading, role = Role.Button,
                    onClick = { onAction(ChatAction.SelectMlsIdentityDevice(identity.userId, identity.deviceId)) },
                ),
                tint = if (selected == identity) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else null,
            ) {
                Column(Modifier.fillMaxWidth().padding(MetoSpacing.sm)) {
                    val label = identity.displayName?.let { "$it (${identity.userId.take(8)})" }
                        ?: identity.userId.take(8)
                    Text(stringResource(Res.string.chat_mls_identity_device_label, label,
                        identity.deviceId), style = MaterialTheme.typography.bodyMedium)
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state.mlsDeviceIdentities.isNotEmpty()) {
            val otherInstallations = state.mlsDeviceIdentities.filterNot(MlsDeviceIdentityUi::isCurrentInstallation)
            Text(
                stringResource(Res.string.chat_mls_identity_progress,
                    otherInstallations.count(MlsDeviceIdentityUi::independentlyChecked),
                    otherInstallations.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected?.isCurrentInstallation == true) {
            MetoSectionCaption(title = stringResource(Res.string.chat_mls_identity_code))
            Text(selected.comparisonCode, style = MaterialTheme.typography.titleMedium)
            // Encode ONLY this native installation's code. Never offer a scannable peer code
            // from our own roster: that would turn a directory-supplied first contact into a
            // one-screen, falsely "independent" comparison.
            val qr = remember(selected.userId, selected.deviceId, selected.comparisonCode) {
                MlsDeviceQrPayload.fromOwnCode(selected.userId, selected.deviceId,
                    selected.comparisonCode)?.encode()?.let { payload ->
                    runCatching { QrCodeEncoder.encode(payload) }.getOrNull()
                }
            }
            if (qr != null) {
                val darkModules = remember(qr) {
                    buildList {
                        for (y in 0 until qr.size) for (x in 0 until qr.size) {
                            if (qr[x, y]) add(y * qr.size + x)
                        }
                    }
                }
                MetoSectionCaption(title = stringResource(Res.string.chat_mls_identity_qr_caption))
                MetoQrCode(matrixSize = qr.size, darkModules = darkModules,
                    contentDescription = stringResource(Res.string.chat_mls_identity_qr_a11y),
                    maxSize = MetoSpacing.qrCodeSize)
            }
        } else if (selected != null) {
            MetoTextField(
                state = entered,
                label = stringResource(Res.string.chat_mls_identity_enter),
                enabled = !state.isMlsIdentityLoading,
                errorText = if (state.isMlsIdentityMismatch)
                    stringResource(Res.string.chat_mls_identity_wrong) else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done, autoCorrectEnabled = false),
                onKeyboardAction = { compare() },
                inputTransformation = MlsCodeInput,
            )
        }
    }
}

/** Keep exactly the 40 decimal digits of the native 128-bit code. Ignore grouping spaces. */
private object MlsCodeInput : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        val current = asCharSequence().toString()
        val normalized = current.filter { it in '0'..'9' }.take(40)
        if (current != normalized) replace(0, length, normalized)
    }
}
