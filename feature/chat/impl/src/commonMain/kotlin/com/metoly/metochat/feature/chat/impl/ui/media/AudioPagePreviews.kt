package com.metoly.metochat.feature.chat.impl.ui.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import com.metoly.metochat.core.designsystem.theme.MetoChatTheme
import kotlinx.collections.immutable.persistentListOf

/** Presentation previews never instantiate a native AudioPlayer or resolve a URL. */
@Composable
private fun AudioPreview(
    voice: Boolean = true,
    playing: Boolean = false,
    preparing: Boolean = false,
    unavailable: Boolean = false,
    fontScale: Float = 1f,
) {
    MetoChatTheme(darkTheme = true) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
            // Reserve representative top/reply chrome; production uses the bars' measured heights.
            Box(Modifier.fillMaxSize().background(Color.Black).padding(horizontal = 24.dp, vertical = 80.dp)) {
                AudioPageContent(
                    pageKey = "preview",
                    audio = MediaContentUi.Audio(
                        isVoice = voice,
                        fileName = if (voice) null else "A quiet evening — live acoustic recording from the harbour.mp3",
                        durationMillis = 243_000L,
                        details = if (voice) "" else "MP3 · 8.4 MB",
                        waveform = if (voice) persistentListOf(18, 42, 76, 30, 94, 62, 37, 81, 48, 24, 66, 93, 52, 29, 74, 46) else persistentListOf(),
                        isUnavailable = unavailable,
                    ),
                    isPlaying = playing, isPreparing = preparing,
                    progress = { 0.38f }, displayPositionMillis = { 92_000L }, durationMillis = { 243_000L },
                    onTogglePlay = {}, onSeek = {},
                )
            }
        }
    }
}

@Preview(name = "Voice · portrait", widthDp = 390, heightDp = 844)
@Composable
private fun VoicePortraitPreview() = AudioPreview()

@Preview(name = "Audio · portrait · long title", widthDp = 390, heightDp = 844)
@Composable
private fun AudioPortraitPreview() = AudioPreview(voice = false)

@Preview(name = "Voice · landscape · playing", widthDp = 844, heightDp = 390)
@Composable
private fun VoiceLandscapePreview() = AudioPreview(playing = true)

@Preview(name = "Audio · landscape · preparing", widthDp = 844, heightDp = 390)
@Composable
private fun AudioLandscapePreview() = AudioPreview(voice = false, preparing = true)

@Preview(name = "Audio · short window · error", widthDp = 640, heightDp = 320)
@Composable
private fun AudioUnavailablePreview() = AudioPreview(voice = false, unavailable = true)

@Preview(name = "Voice · large text · scroll fallback", widthDp = 568, heightDp = 320)
@Composable
private fun VoiceLargeTextPreview() = AudioPreview(fontScale = 2f)

@Preview(name = "Audio · tablet", widthDp = 1024, heightDp = 768)
@Composable
private fun AudioTabletPreview() = AudioPreview(voice = false)
