@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.profile.impl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

/**
 * The two key sheets as the design shows them (ADR 0048 §2.9). The sheets themselves need their use
 * cases; the content is what the eye reads, so it is what these previews draw — the disc header, the
 * design-system password fields, the notice card and the single primary action.
 */

@Preview
@Composable
private fun KeyBackupSheetLightPreview() {
    MetoChatTheme(darkTheme = false) {
        KeyBackupSheetContent(
            passwordState = rememberTextFieldState("correct horse"),
            confirmState = rememberTextFieldState("correct horse"),
            canSubmit = true,
            isSaving = false,
            didFail = false,
            onDismissFailure = {},
            onSubmit = {},
            onMoveToConfirm = {},
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun KeyBackupSheetDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        KeyBackupSheetContent(
            passwordState = rememberTextFieldState("correct horse"),
            // Mismatched on purpose: this is the only state with something to say.
            confirmState = rememberTextFieldState("correct hors"),
            canSubmit = false,
            isSaving = false,
            didFail = true,
            onDismissFailure = {},
            onSubmit = {},
            onMoveToConfirm = {},
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun KeyRestoreSheetLightPreview() {
    MetoChatTheme(darkTheme = false) {
        KeyRestoreSheetContent(
            passwordState = rememberTextFieldState("correct horse"),
            isRestoring = false,
            failure = RestoreFailureUi.WrongPassword,
            onDismissFailure = {},
            onSubmit = {},
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}

@Preview
@Composable
private fun KeyRestoreSheetDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        KeyRestoreSheetContent(
            passwordState = rememberTextFieldState(),
            isRestoring = true,
            failure = null,
            onDismissFailure = {},
            onSubmit = {},
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(MetoSpacing.lg),
        )
    }
}
