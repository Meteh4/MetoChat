package com.metoly.metochat.feature.chat.impl.ui.component.bubble

import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SeenPhotoSourcesTest {

    @Test
    fun aSourceThatWasNeverMarkedHasNotAppeared() {
        val source = MediaSource.Remote(path = "photos/seen-photo-sources/never-marked.jpg")

        assertFalse(SeenPhotoSources.hasAppeared(source))
    }

    @Test
    fun markingASourceMakesItAppearSeen() {
        val source = MediaSource.Remote(path = "photos/seen-photo-sources/marked-once.jpg")

        SeenPhotoSources.markAppeared(source)

        assertTrue(SeenPhotoSources.hasAppeared(source))
    }

    @Test
    fun equalSourcesShareTheSameSeenState() {
        val first = MediaSource.Remote(path = "photos/seen-photo-sources/shared.jpg")
        val second = MediaSource.Remote(path = "photos/seen-photo-sources/shared.jpg")

        SeenPhotoSources.markAppeared(first)

        assertTrue(SeenPhotoSources.hasAppeared(second))
    }

    @Test
    fun aLocalCopyOfAPhotoIsTrackedSeparatelyFromItsRemoteSource() {
        val remote = MediaSource.Remote(path = "photos/seen-photo-sources/downloaded.jpg")
        val local = MediaSource.Local(uri = "/tmp/seen-photo-sources/downloaded.jpg")

        SeenPhotoSources.markAppeared(remote)

        assertFalse(SeenPhotoSources.hasAppeared(local))
    }
}
