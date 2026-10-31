package com.metoly.metochat.feature.chat.impl.ui

import androidx.compose.runtime.Composable

/**
 * A directory key change could be a reinstall, a restore, or a server substitution. The old key
 * remains pinned until the user enters/scans the new number from the peer on another channel;
 * tapping a button alone cannot verify it (ADR 0048 §2.2).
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
) {
    SafetyNumberVerificationDialog(
        safetyNumber = newSafetyNumber,
        isMismatch = isMismatch,
        onConfirm = onAccept,
        onDismiss = onDismiss,
        onMismatch = onMismatch,
        canScan = canScan,
        onScan = onScan,
        isKeyChange = true,
    )
}
