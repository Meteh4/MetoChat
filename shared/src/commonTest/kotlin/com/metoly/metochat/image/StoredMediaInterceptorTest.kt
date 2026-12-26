@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.image

import coil3.intercept.Interceptor
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.domain.media.repository.MediaFileRepository
import com.metoly.metochat.core.domain.media.repository.MediaRepository
import com.metoly.metochat.core.model.media.AuthorizedUrl
import com.metoly.metochat.core.model.media.MediaError
import com.metoly.metochat.core.model.media.MediaFileKind
import com.metoly.metochat.core.model.media.MediaSource
import com.metoly.metochat.core.model.media.StoredMediaFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath

/**
 * A remote source becomes the device-local copy when this device already downloaded it, else the
 * stable authorized URL with its headers; the URL never changes, so Coil's caches survive token
 * refreshes. A local source becomes its file path or URI.
 */
class StoredMediaInterceptorTest {

    private val remote = MediaSource.Remote("chat/photo.jpg")
    private val local = MediaSource.Local("/device/photo.jpg")

    @Test
    fun aDownloadedCopyIsUsedWithoutAnotherAuthorization() = runTest {
        val mediaFiles = FakeMediaFiles(localCopy = "/media/photo.jpg")
        val interceptor = StoredMediaInterceptor(FakeMediaRepository(), mediaFiles)

        val result = interceptor.intercept(FakeChain(remote))

        assertEquals("/media/photo.jpg".toPath(), dataOf(result))
        assertEquals(listOf(remote.path), mediaFiles.localFileForCalls)
    }

    @Test
    fun withoutACopyTheAuthorizedUrlAndItsHeadersAreUsed() = runTest {
        val mediaFiles = FakeMediaFiles(localCopy = null)
        val interceptor = StoredMediaInterceptor(FakeMediaRepository(), mediaFiles)

        val result = interceptor.intercept(FakeChain(remote))

        assertEquals("https://storage.test/chat/photo.jpg", dataOf(result))
    }

    @Test
    fun aLocalSourceStaysALocalFile() = runTest {
        val interceptor = StoredMediaInterceptor(FakeMediaRepository(), FakeMediaFiles(localCopy = null))

        val result = interceptor.intercept(FakeChain(local))

        assertTrue(dataOf(result).toString().endsWith("photo.jpg"))
    }

    private fun dataOf(result: coil3.request.ImageResult): Any =
        (result as SuccessResult).request.data

    private class FakeChain(data: Any) : Interceptor.Chain {
        private var current: ImageRequest = ImageRequest.Builder(data).build()
        var proceededWith: ImageRequest? = null

        override val request: ImageRequest get() = current

        override fun withRequest(request: ImageRequest): Interceptor.Chain = apply { current = request }

        override suspend fun proceed(): coil3.request.ImageResult {
            proceededWith = current
            return SuccessResult(current, current.memoryCacheKey, current.diskCacheKey)
        }
    }

    private class FakeMediaRepository : MediaRepository {
        override fun authorizedUrl(path: String): AuthorizedUrl =
            AuthorizedUrl(url = "https://storage.test/$path", headers = mapOf("Authorization" to "Bearer test"))

        override suspend fun playbackUrl(path: String, forceRefresh: Boolean): AppResult<String, MediaError> =
            AppResult.Success("https://storage.test/$path")

        override suspend fun loadImageBytes(source: MediaSource): AppResult<ByteArray, MediaError> =
            AppResult.Failure(MediaError.Network)
    }

    private class FakeMediaFiles(private val localCopy: String?) : MediaFileRepository {
        val localFileForCalls = mutableListOf<String>()
        private val stored = MutableStateFlow<List<StoredMediaFile>>(emptyList())

        override suspend fun localFileFor(path: String): String? {
            localFileForCalls += path
            return localCopy
        }

        override fun storedFiles(): Flow<List<StoredMediaFile>> = stored

        override suspend fun ensureDownloaded(
            path: String,
            fileName: String,
            kind: MediaFileKind,
            mimeType: String?,
            sizeBytes: Long?,
            onProgress: (Float?) -> Unit,
        ): AppResult<String, MediaError> = AppResult.Success(localCopy ?: "/media/$path")

        override suspend fun delete(path: String) = Unit

        override suspend fun deleteAll() = Unit

        override suspend fun markSavedToDevice(path: String) = Unit
    }
}
