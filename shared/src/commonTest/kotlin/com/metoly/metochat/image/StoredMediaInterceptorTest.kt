@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class StoredMediaInterceptorTest {
    private val sealed = MediaSource.Remote("chat/photo", FileKey("key", "nonce", 1024), sizeBytes = 123)
    private val plain = MediaSource.Remote("chat/legacy.jpg")

    @Test
    fun downloadedCopyIsUsedForSealedAndLegacyImagesWithoutAnotherDownload() = runTest {
        for (source in listOf(sealed, plain)) {
            val result = resolveImageLocalCopy(source, { path ->
                assertEquals(source.path, path)
                "/media/photo.jpg"
            }, { error("Already downloaded") })
            assertEquals("/media/photo.jpg", result)
        }
    }

    @Test
    fun sealedImageWithoutPersistentCopyIsOpenedWithItsFullSource() = runTest {
        val result = resolveImageLocalCopy(sealed, { null }, { source ->
            assertEquals(sealed, source)
            AppResult.Success("/cache/photo.jpg")
        })
        assertEquals("/cache/photo.jpg", result)
    }

    @Test
    fun unsealedImageWithoutCopyCanUseTheRemoteUrl() = runTest {
        assertNull(resolveImageLocalCopy(plain, { null }, { error("Not sealed") }))
    }

    @Test
    fun failedOrMissingDecryptedCopyNeverFallsBackToCiphertext() = runTest {
        assertFailsWith<IllegalStateException> {
            resolveImageLocalCopy(sealed, { null }, { AppResult.Failure(MediaError.Network) })
        }
        assertFailsWith<IllegalStateException> {
            resolveImageLocalCopy(sealed, { null }, { AppResult.Success(null) })
        }
    }
}
