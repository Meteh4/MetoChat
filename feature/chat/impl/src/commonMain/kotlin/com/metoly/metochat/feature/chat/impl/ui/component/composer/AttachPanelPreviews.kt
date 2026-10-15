package com.metoly.metochat.feature.chat.impl.ui.component.composer

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import com.metoly.metochat.core.model.media.DeviceMediaThumbnail
import com.metoly.metochat.feature.chat.impl.ui.attachment.AttachmentPickers
import com.metoly.metochat.feature.chat.impl.ui.attachment.PhotoLibraryAccess
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaItemUi
import com.metoly.metochat.feature.chat.impl.ui.model.RecentMediaUi
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val PreviewPickers = AttachmentPickers(
    pickMedia = {},
    takePhoto = {},
    pickDocuments = {},
    pickAudio = {},
    pickStickers = {},
    pickStickerPhoto = {},
)
private val PreviewAccess = PhotoLibraryAccess(request = {}, openSettings = {}, editSelection = {})

private val PreviewRecent = RecentMediaUi.Loaded(
    items = List(11) { index ->
        RecentMediaItemUi(
            id = "media-$index",
            thumbnail = DeviceMediaThumbnail("media-$index"),
            isVideo = index % 4 == 1,
            duration = if (index % 4 == 1) "0:${(10 + index).toString().padStart(2, '0')}" else null,
        )
    }.toImmutableList(),
    isLimited = true,
)

@Composable
private fun AttachPanelPreview(recent: RecentMediaUi, darkTheme: Boolean) {
    MetoChatTheme(darkTheme = darkTheme) {
        AttachPanel(
            state = AttachPanelState.Open,
            pickers = PreviewPickers,
            recentMedia = recent,
            selectedRecentMedia = persistentListOf("media-2", "media-0"),
            importingRecentMedia = persistentListOf("media-5"),
            photoAccess = PreviewAccess,
            onToggleRecentMedia = {},
            onContinue = {},
            onChosen = {},
            onYielded = {},
        )
    }
}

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

@Preview
@Composable
private fun AttachPanelRecentDarkPreview() {
    AttachPanelPreview(PreviewRecent, darkTheme = true)
}

@Preview
@Composable
private fun AttachPanelRecentLightPreview() {
    AttachPanelPreview(PreviewRecent, darkTheme = false)
}

@Preview
@Composable
private fun AttachPanelAccessDarkPreview() {
    AttachPanelPreview(RecentMediaUi.NeedsAccess(isDenied = false), darkTheme = true)
}

@Preview
@Composable
private fun AttachPanelAccessLightPreview() {
    AttachPanelPreview(RecentMediaUi.NeedsAccess(isDenied = true), darkTheme = false)
}
