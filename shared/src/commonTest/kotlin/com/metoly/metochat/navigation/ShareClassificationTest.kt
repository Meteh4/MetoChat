package com.metoly.metochat.navigation

import com.metoly.metochat.core.model.media.LocalFile
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShareClassificationTest {
    @Test
    fun mimeTypeTakesPrecedenceAndUnknownTypeFallsBackToExtension() {
        assertTrue(LocalFile("/a/image.jpg", "image.jpg", 12, "application/pdf").isDocumentShare())
        assertFalse(LocalFile("/a/image.jpg", "image.jpg", 12, null).isDocumentShare())
        assertTrue(LocalFile("/a/song.mp3", "song.mp3", 12, "audio/mpeg").isAudioShare())
        assertTrue(LocalFile("/a/song.mp3", "song.mp3", 12, "application/octet-stream").isDocumentShare())
    }
}
