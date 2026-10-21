@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportStatus
import com.metoly.metochat.core.network.media.StorageRejectedException
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import com.metoly.metochat.core.network.user.dto.DataExportJobDto
import com.metoly.metochat.core.network.user.dto.ProfileDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.RawSink

@OptIn(ExperimentalCoroutinesApi::class)
class DataExportRepositoryTest {

    @Test
    fun `maps MC024-MC027 and StorageRejectedException to DataExportError`() {
        assertEquals(
            DataExportError.RateLimited,
            RemoteFailure.Domain(RemoteErrorCodes.DSAR_EXPORT_RATE_LIMITED).toDataExportError(),
        )
        assertEquals(
            DataExportError.AlreadyInProgress,
            RemoteFailure.Domain(RemoteErrorCodes.DSAR_EXPORT_IN_PROGRESS).toDataExportError(),
        )
        assertEquals(
            DataExportError.ArchiveNotReady,
            RemoteFailure.Domain(RemoteErrorCodes.DSAR_EXPORT_NOT_READY).toDataExportError(),
        )
        assertEquals(
            DataExportError.InvalidDeliveryMethod,
            RemoteFailure.Domain(RemoteErrorCodes.DSAR_EXPORT_INVALID_DELIVERY_METHOD).toDataExportError(),
        )
        assertEquals(
            DataExportError.ArchiveNotReady,
            StorageRejectedException(StorageRejectedException.Reason.NotFound, "u/j/export.zip").toDataExportError(),
        )
        assertEquals(
            DataExportError.SessionExpired,
            StorageRejectedException(StorageRejectedException.Reason.Unauthorized, "u/j/export.zip").toDataExportError(),
        )
    }

    @Test
    fun `cold start with signed-in owner automatically refreshes latestJob`() = runTest {
        val owner = FakeDataOwner("user-1")
        val remote = FakeDataExportUserRemoteDataSource()
        remote.currentJob = remote.readyDto
        val repository = SupabaseDataExportRepository(
            remote = remote,
            owner = owner,
            files = FakeLocalFileStore(),
            applicationScope = backgroundScope,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            pollInterval = 60.seconds,
        )

        advanceUntilIdle()
        assertEquals("job-1", repository.latestJob.value?.id)
        assertEquals(DataExportStatus.READY, repository.latestJob.value?.status)
    }

    @Test
    fun `requestExport enqueues job, nudges worker, and updates latestJob`() = runTest {
        val owner = FakeDataOwner("user-1")
        val remote = FakeDataExportUserRemoteDataSource()
        val files = FakeLocalFileStore()
        val repository = SupabaseDataExportRepository(
            remote = remote,
            owner = owner,
            files = files,
            applicationScope = backgroundScope,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            pollInterval = 60.seconds,
        )

        val requestResult = repository.requestExport(DataExportDeliveryMethod.IN_APP)
        assertTrue(requestResult is AppResult.Success)
        assertEquals("in_app", remote.lastRequestedDeliveryMethod)

        advanceUntilIdle()
        assertEquals(listOf("job-1"), remote.triggeredJobIds)
        val latest = repository.latestJob.value
        assertEquals("job-1", latest?.id)
        assertEquals(DataExportStatus.READY, latest?.status)
    }

    @Test
    fun `downloadExportArchive streams zip to exportsDirectory, quantizes progress, and reuses cached file`() = runTest {
        val owner = FakeDataOwner("user-1")
        val remote = FakeDataExportUserRemoteDataSource()
        remote.chunkCount = 500
        val files = FakeLocalFileStore()
        val repository = SupabaseDataExportRepository(
            remote = remote,
            owner = owner,
            files = files,
            applicationScope = backgroundScope,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            pollInterval = 60.seconds,
        )

        val readyDto = remote.readyDto.copy(sizeBytes = 500L * remote.archiveBytes.size)
        remote.currentJob = readyDto
        val refreshResult = repository.refreshLatestJob()
        assertTrue(refreshResult is AppResult.Success)
        val job = (refreshResult as AppResult.Success).data!!

        val progressSamples = mutableListOf<Float?>()
        val downloadResult = repository.downloadExportArchive(job) { progressSamples += it }
        assertTrue(downloadResult is AppResult.Success)
        val localPath = (downloadResult as AppResult.Success).data
        assertEquals("cache/exports/job-1/metochat-export-2026-10-21.zip", localPath)
        assertEquals(1, remote.downloadCount)
        assertTrue(progressSamples.last() == 1f)
        // 500 network chunks are quantized to whole percentage steps (<= 103 callbacks including initial 0f & final 1f).
        assertTrue(progressSamples.size <= 103, "Expected quantized progress updates, got ${progressSamples.size}")

        // Second download reuses the cached file without hitting Storage again.
        val secondResult = repository.downloadExportArchive(job)
        assertEquals(AppResult.Success(localPath), secondResult)
        assertEquals(1, remote.downloadCount)
    }

    @Test
    fun `signing out clears latestJob state immediately`() = runTest {
        val owner = FakeDataOwner("user-1")
        val remote = FakeDataExportUserRemoteDataSource()
        remote.currentJob = remote.readyDto
        val repository = SupabaseDataExportRepository(
            remote = remote,
            owner = owner,
            files = FakeLocalFileStore(),
            applicationScope = backgroundScope,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            pollInterval = 60.seconds,
        )

        repository.refreshLatestJob()
        assertEquals("job-1", repository.latestJob.value?.id)

        owner.userId.value = null
        advanceUntilIdle()
        assertNull(repository.latestJob.value)
    }
}

private class FakeDataOwner(initialUserId: String?) : LocalDataOwner {
    override val userId: MutableStateFlow<String?> = MutableStateFlow(initialUserId)
}

private class FakeDataExportUserRemoteDataSource : UserRemoteDataSource {
    val signals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val triggeredJobIds = mutableListOf<String>()
    var lastRequestedDeliveryMethod: String? = null
    var downloadCount: Int = 0
    var chunkCount: Int = 1
    val archiveBytes: ByteArray = "PK\u0003\u0004metochat-export".encodeToByteArray()

    val pendingDto = DataExportJobDto(
        id = "job-1",
        userId = "user-1",
        deliveryMethod = "in_app",
        status = "pending",
        requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
        nextAllowedRequestAt = Instant.parse("2026-10-22T10:00:00Z"),
    )

    val readyDto = DataExportJobDto(
        id = "job-1",
        userId = "user-1",
        deliveryMethod = "in_app",
        status = "ready",
        storagePath = "user-1/job-1/metochat-export-2026-10-21.zip",
        fileName = "metochat-export-2026-10-21.zip",
        sizeBytes = archiveBytes.size.toLong(),
        requestedAt = Instant.parse("2026-10-21T10:00:00Z"),
        completedAt = Instant.parse("2026-10-21T10:00:05Z"),
        expiresAt = Instant.parse("2026-10-22T10:00:05Z"),
        nextAllowedRequestAt = Instant.parse("2026-10-22T10:00:00Z"),
    )

    var currentJob: DataExportJobDto? = null

    override suspend fun getLatestDataExportJob(): DataExportJobDto? = currentJob

    override suspend fun requestDataExport(deliveryMethod: String): DataExportJobDto {
        lastRequestedDeliveryMethod = deliveryMethod
        val created = pendingDto.copy(deliveryMethod = deliveryMethod)
        currentJob = created
        return created
    }

    override suspend fun triggerDataExportWorker(jobId: String) {
        triggeredJobIds += jobId
        currentJob = readyDto.copy(deliveryMethod = currentJob?.deliveryMethod ?: "in_app")
    }

    override suspend fun downloadDataExportArchive(storagePath: String, destination: RawSink) {
        downloadCount++
        destination.use { sink ->
            repeat(chunkCount) {
                sink.write(Buffer().apply { write(archiveBytes) }, archiveBytes.size.toLong())
            }
        }
    }

    override fun observeDataExportSignals(userId: String): Flow<Unit> = signals

    override suspend fun fetchProfile(userId: String): ProfileDto? = null
    override suspend fun findByUsername(username: String): ProfileDto? = null
    override suspend fun updateDetails(
        userId: String,
        firstName: String,
        lastName: String?,
        displayName: String,
        username: String,
    ): ProfileDto = error("Unused")
    override suspend fun updateBio(userId: String, bio: String?): ProfileDto = error("Unused")
    override suspend fun updateAvatarUrl(userId: String, avatarUrl: String?): ProfileDto = error("Unused")
    override suspend fun uploadAvatar(path: String, bytes: ByteArray, contentType: String): String = error("Unused")
    override suspend fun deleteAvatars(paths: List<String>) = Unit
    override suspend fun deleteAccount(email: String, code: String) = Unit
}
