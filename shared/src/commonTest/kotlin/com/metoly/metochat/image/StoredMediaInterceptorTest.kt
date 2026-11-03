@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class StoredMediaInterceptorTest {
    @Test
    fun aSealedPhotoNeverFallsBackToAnAuthenticatedCiphertextUrl() = runTest {
        val sealed = MediaSource.Remote("mls/conversation/sender/client/0.bin",
            FileKey("A".repeat(43), "B".repeat(11), 64 * 1024), 71, "jpg")
        var response: AppResult<String?, MediaError> = AppResult.Failure(MediaError.Network)
        val repository = object : MediaRepository {
            override fun authorizedUrl(path: String): AuthorizedUrl =
                error("A sealed image must never request its Storage URL")
            override suspend fun playbackUrl(path: String): AppResult<String, MediaError> =
                error("Not used by Coil")
            override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> =
                error("Not used by Coil")
            override suspend fun decryptedCopy(source: MediaSource.Remote): AppResult<String?, MediaError> {
                assertEquals(sealed, source)
                return response
            }
        }

        assertFailsWith<IllegalArgumentException> {
            sealedImageFile(repository, MediaSource.Remote(sealed.path))
        }
        assertFailsWith<IllegalStateException> { sealedImageFile(repository, sealed) }
        response = AppResult.Success(null)
        assertFailsWith<IllegalStateException> { sealedImageFile(repository, sealed) }
        response = AppResult.Success("/cache/opened.jpg")
        assertEquals("/cache/opened.jpg", sealedImageFile(repository, sealed))
    }
}
