@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui.attachment.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.designsystem.theme.MetoSpacing
import com.metoly.metochat.core.domain.validation.MessageLimits

/** The editor's line about a video's size over the black the player sits on (ADR 0044). */
@Composable
private fun NoticePreview(notice: VideoSendNotice, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        Column(
            modifier = Modifier.background(Color.Black).padding(MetoSpacing.md),
        ) {
            VideoSendNoticeLine(notice = notice, modifier = Modifier.padding(vertical = MetoSpacing.xs))
        }
    }
}

private val AsPicked = VideoSendNotice(
    state = VideoSendState.AsPicked,
    sizeBytes = 34L * 1024 * 1024,
    maxBytes = MessageLimits.MAX_FILE_BYTES,
)

private val AsPickedTooLarge = VideoSendNotice(
    state = VideoSendState.AsPickedTooLarge,
    sizeBytes = 412L * 1024 * 1024,
    maxBytes = MessageLimits.MAX_FILE_BYTES,
)

private val TooLarge = VideoSendNotice(
    state = VideoSendState.TooLarge,
    sizeBytes = 96L * 1024 * 1024,
    maxBytes = MessageLimits.MAX_FILE_BYTES,
)

@Preview
@Composable
private fun VideoSendNoticeAsPickedPreview() {
    NoticePreview(AsPicked, darkTheme = true)
}

@Preview
@Composable
private fun VideoSendNoticeAsPickedTooLargePreview() {
    NoticePreview(AsPickedTooLarge, darkTheme = true)
}

@Preview
@Composable
private fun VideoSendNoticeTooLargePreview() {
    NoticePreview(TooLarge, darkTheme = false)
}
