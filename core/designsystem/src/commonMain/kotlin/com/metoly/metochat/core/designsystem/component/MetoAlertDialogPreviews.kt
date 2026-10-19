@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.icon.MetoIcons
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSettingColors
import com.metoly.metochat.core.designsystem.theme.MetoSpacing

@Preview
@Composable
private fun MetoAlertDialogLightPreview() {
    MetoChatTheme(darkTheme = false) {
        MetoAlertDialogPreviewContent()
    }
}

@Preview
@Composable
private fun MetoAlertDialogDarkPreview() {
    MetoChatTheme(darkTheme = true) {
        MetoAlertDialogPreviewContent()
    }
}

/** The cards without their windows: a destructive question, one with two ways, one that asks for a name. */
@Composable
private fun MetoAlertDialogPreviewContent(modifier: Modifier = Modifier) {
    Surface(modifier = modifier) {
        Column(
            modifier = Modifier.padding(MetoSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(MetoSpacing.lg),
        ) {
            MetoAlertDialogCard(
                title = "Delete this chat?",
                body = "The chat with Jane and all its messages are removed from your account.",
                icon = MetoIcons.Delete,
                tint = MaterialTheme.colorScheme.error,
                confirm = MetoDialogAction("Delete", onClick = {}, isDestructive = true),
                alternatives = emptyList(),
                dismiss = MetoDialogAction("Cancel", onClick = {}),
                content = null,
            )
            MetoAlertDialogCard(
                title = "Delete message?",
                body = "You can delete it for everyone for a while after sending it.",
                icon = MetoIcons.Delete,
                tint = MaterialTheme.colorScheme.error,
                confirm = MetoDialogAction("Delete for everyone", onClick = {}, isDestructive = true, loading = true),
                alternatives = listOf(MetoDialogAction("Delete for me", onClick = {}, isDestructive = true)),
                dismiss = MetoDialogAction("Cancel", onClick = {}),
                content = null,
            )
            MetoAlertDialogCard(
                title = "New sticker pack",
                body = null,
                icon = MetoIcons.Collections,
                tint = MetoSettingColors.Profile,
                confirm = MetoDialogAction("Save", onClick = {}),
                alternatives = emptyList(),
                dismiss = MetoDialogAction("Cancel", onClick = {}),
                content = { MetoTextField(state = rememberTextFieldState("Weekend"), label = "Pack name") },
            )
        }
    }
}
