@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.user

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.domain.user.repository.DataExportRepository
import com.metoly.metochat.core.model.user.DataExportDeliveryMethod
import com.metoly.metochat.core.model.user.DataExportError
import com.metoly.metochat.core.model.user.DataExportJob
import com.metoly.metochat.core.model.user.DataExportStatus
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.user.UserRemoteDataSource
import com.metoly.metochat.core.network.user.dto.DataExportJobDto
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.Buffer
import kotlinx.io.RawSink

internal class SupabaseDataExportRepository(
    private val remote: UserRemoteDataSource,
    private val owner: LocalDataOwner,
    private val files: LocalFileStore,
    private val applicationScope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val pollInterval: Duration = DEFAULT_POLL_INTERVAL,
) : DataExportRepository {

    private val log = Logger.withTag("DataExportRepository")
    private val _latestJob = MutableStateFlow<DataExportJob?>(null)
    private val downloadMutex = Mutex()

    override val latestJob: StateFlow<DataExportJob?> = _latestJob.asStateFlow()

    init {
        applicationScope.launch {
            owner.userId.collectLatest { userId ->
                _latestJob.value = null
                if (userId == null) return@collectLatest
                coroutineScope {
                    launch {
                        refreshForOwner(expectedUserId = userId)
                    }
                    launch {
                        remote.observeDataExportSignals(userId).collect {
                            refreshForOwner(expectedUserId = userId)
                        }
                    }
                    launch {
                        _latestJob
                            .map { job -> job?.isActive == true }
                            .distinctUntilChanged()
                            .collectLatest { isActive ->
                                if (!isActive) return@collectLatest
                                while (true) {
                                    delay(pollInterval)
                                    refreshForOwner(expectedUserId = userId)
                                }
                            }
                    }
                }
            }
        }
    }

    override suspend fun refreshLatestJob(): AppResult<DataExportJob?, DataExportError> {
        val currentUserId = owner.userId.value ?: return AppResult.Failure(DataExportError.SessionExpired)
        return suspendRunCatching { remote.getLatestDataExportJob()?.toDomain() }
            .fold(
                onSuccess = { job ->
                    if (owner.userId.value == currentUserId) {
                        _latestJob.value = job
                    }
                    AppResult.Success(job)
                },
                onFailure = { error ->
                    log.w(error) { "Refreshing latest DSAR data export job failed" }
                    AppResult.Failure(error.toDataExportError())
                },
            )
    }

    override suspend fun requestExport(
        deliveryMethod: DataExportDeliveryMethod,
    ): AppResult<DataExportJob, DataExportError> {
        val currentUserId = owner.userId.value ?: return AppResult.Failure(DataExportError.SessionExpired)
        return suspendRunCatching { remote.requestDataExport(deliveryMethod.wireName).toDomain() }
            .fold(
                onSuccess = { job ->
                    if (owner.userId.value == currentUserId) {
                        _latestJob.value = job
                    }
                    applicationScope.launch {
                        suspendRunCatching { remote.triggerDataExportWorker(job.id) }
                            .onFailure { log.d(it) { "Client worker nudge for DSAR job ${job.id} did not complete; relying on server trigger" } }
                        refreshForOwner(expectedUserId = currentUserId)
                    }
                    AppResult.Success(job)
                },
                onFailure = { error ->
                    log.w(error) { "Requesting DSAR data export failed" }
                    val mapped = error.toDataExportError()
                    if (mapped == DataExportError.RateLimited || mapped == DataExportError.AlreadyInProgress) {
                        applicationScope.launch { refreshForOwner(expectedUserId = currentUserId) }
                    }
                    AppResult.Failure(mapped)
                },
            )
    }

    override suspend fun downloadExportArchive(
        job: DataExportJob,
        onProgress: (Float?) -> Unit,
    ): AppResult<String, DataExportError> = withContext(ioDispatcher) {
        downloadMutex.withLock {
            val currentUserId = owner.userId.value ?: return@withLock AppResult.Failure(DataExportError.SessionExpired)
            if (job.userId.value != currentUserId || !job.canDownload) {
                return@withLock AppResult.Failure(DataExportError.ArchiveNotReady)
            }
            val storagePath = job.storagePath?.takeIf { it.isNotBlank() }
                ?: return@withLock AppResult.Failure(DataExportError.ArchiveNotReady)

            val fileName = sanitizeArchiveName(job.fileName, job.id)
            val jobDirectory = files.child(files.exportsDirectory(), job.id)
            val target = files.child(jobDirectory, fileName)

            if (files.exists(target)) {
                val existingSize = runCatching { files.size(target) }.getOrDefault(0L)
                if (existingSize > 0L && (job.sizeBytes == null || existingSize == job.sizeBytes)) {
                    onProgress(1f)
                    return@withLock AppResult.Success(target)
                }
                files.delete(target)
            }

            val partial = "$target$PARTIAL_SUFFIX"
            return@withLock try {
                val expectedSize = job.sizeBytes?.takeIf { it > 0L }
                onProgress(if (expectedSize == null) null else 0f)
                remote.downloadDataExportArchive(
                    storagePath = storagePath,
                    destination = ExportCountingSink(
                        delegate = files.create(partial),
                        totalBytes = expectedSize,
                        onProgress = onProgress,
                    ),
                )
                files.move(partial, target)
                onProgress(1f)
                AppResult.Success(target)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { files.delete(partial) }
                throw cancelled
            } catch (error: Exception) {
                log.w(error) { "Downloading DSAR export archive $storagePath failed" }
                withContext(NonCancellable) { files.delete(partial) }
                AppResult.Failure(error.toDataExportError())
            }
        }
    }

    private suspend fun refreshForOwner(expectedUserId: String) {
        if (owner.userId.value != expectedUserId) return
        suspendRunCatching { remote.getLatestDataExportJob()?.toDomain() }
            .onSuccess { job ->
                if (owner.userId.value == expectedUserId) {
                    _latestJob.value = job
                }
            }
            .onFailure { log.w(it) { "Background refresh of DSAR export job failed" } }
    }

    private fun sanitizeArchiveName(rawName: String?, jobId: String): String {
        val cleaned = rawName
            ?.trim()
            ?.replace(Regex("[^A-Za-z0-9._-]"), "_")
            ?.trim('.', '_')
            .orEmpty()
        if (cleaned.isEmpty()) return "metochat-export-$jobId.zip"
        return if (cleaned.endsWith(".zip", ignoreCase = true)) cleaned else "$cleaned.zip"
    }

    private companion object {
        const val PARTIAL_SUFFIX = ".part"
        val DEFAULT_POLL_INTERVAL: Duration = 4.seconds
    }
}

internal fun DataExportJobDto.toDomain(): DataExportJob = DataExportJob(
    id = id,
    userId = UserId(userId),
    deliveryMethod = DataExportDeliveryMethod.fromWireName(deliveryMethod),
    status = DataExportStatus.fromWireName(status),
    storagePath = storagePath,
    fileName = fileName,
    sizeBytes = sizeBytes,
    errorCode = errorCode,
    requestedAt = requestedAt,
    completedAt = completedAt,
    expiresAt = expiresAt,
    emailSentAt = emailSentAt,
    nextAllowedRequestAt = nextAllowedRequestAt,
)

/**
 * Quantizes byte progress into whole percentage points (`0..100`) so streaming a multi-megabyte
 * `.zip` archive emits at most 101 progress updates instead of triggering a recomposition on every
 * 4–8 KB network chunk (`R-PERF-5`).
 */
private class ExportCountingSink(
    private val delegate: RawSink,
    private val totalBytes: Long?,
    private val onProgress: (Float?) -> Unit,
) : RawSink by delegate {

    private var writtenBytes: Long = 0L
    private var lastReportedPercent: Int = -1

    override fun write(source: Buffer, byteCount: Long) {
        delegate.write(source, byteCount)
        if (totalBytes != null && totalBytes > 0L) {
            writtenBytes += byteCount
            val ratio = (writtenBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            val percent = (ratio * 100f).toInt()
            if (percent > lastReportedPercent) {
                lastReportedPercent = percent
                onProgress(percent / 100f)
            }
        }
    }
}
