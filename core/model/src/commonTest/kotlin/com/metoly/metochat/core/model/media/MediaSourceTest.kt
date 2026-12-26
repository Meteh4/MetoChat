package com.metoly.metochat.core.model.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class MediaSourceTest {

    @Test
    fun equalRemoteSourcesShareTheSameStableCacheKey() {
        val first = MediaSource.Remote(path = "conversations/1/photo.jpg")
        val second = MediaSource.Remote(path = "conversations/1/photo.jpg")

        assertEquals(first.stableCacheKey, second.stableCacheKey)
    }

    @Test
    fun theStableCacheKeyIgnoresTheDeclaredSize() {
        // The object path alone identifies the file in Storage; the declared size is not part of
        // the file's identity for caching.
        val bare = MediaSource.Remote(path = "conversations/1/photo.jpg")
        val sized = MediaSource.Remote(
            path = "conversations/1/photo.jpg",
            sizeBytes = 1_234L,
        )

        assertEquals(bare.stableCacheKey, sized.stableCacheKey)
    }

    @Test
    fun differentRemotePathsHaveDifferentStableCacheKeys() {
        val first = MediaSource.Remote(path = "conversations/1/photo.jpg")
        val second = MediaSource.Remote(path = "conversations/2/photo.jpg")

        assertNotEquals(first.stableCacheKey, second.stableCacheKey)
    }

    @Test
    fun aLocalCopyHasADifferentStableCacheKeyFromARemoteSourceWithTheSameText() {
        // A Local uri and a Remote path are different kinds of identity: one is not a cached
        // resolution of the other, so their keys must never collide even if the raw text matches.
        val remote = MediaSource.Remote(path = "shared/name.jpg")
        val local = MediaSource.Local(uri = "shared/name.jpg")

        assertNotEquals(remote.stableCacheKey, local.stableCacheKey)
    }

    @Test
    fun equalLocalSourcesShareTheSameStableCacheKey() {
        val first = MediaSource.Local(uri = "/tmp/staged/photo.jpg")
        val second = MediaSource.Local(uri = "/tmp/staged/photo.jpg")

        assertEquals(first.stableCacheKey, second.stableCacheKey)
    }
}
