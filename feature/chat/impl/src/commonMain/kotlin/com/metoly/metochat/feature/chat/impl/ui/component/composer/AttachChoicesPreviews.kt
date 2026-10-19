@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers

private val PreviewPickers = AttachmentPickers(
    pickMedia = {},
    takePhoto = {},
    pickDocuments = {},
    pickAudio = {},
    pickStickers = {},
    pickStickerPhoto = {},
)

@Composable
private fun AttachChoicesPreview(darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        AttachChoices(
            pickers = PreviewPickers,
            onPickMedia = {},
            onTakePhoto = {},
            onPickDocuments = {},
            onPickAudio = {},
            onPickLocation = {},
            onPickSticker = {},
            onPickPoll = {},
        )
    }
}

@Preview
@Composable
private fun AttachChoicesDarkPreview() {
    AttachChoicesPreview(darkTheme = true)
}

@Preview
@Composable
private fun AttachChoicesLightPreview() {
    AttachChoicesPreview(darkTheme = false)
}
