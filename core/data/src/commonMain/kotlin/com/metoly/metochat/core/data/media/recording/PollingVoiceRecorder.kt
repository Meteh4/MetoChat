@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media.recording

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.data.media.LocalFileStore
import com.metoly.metochat.core.domain.media.recording.VoiceRecorder
import com.metoly.metochat.core.domain.validation.MessageLimits
import com.metoly.metochat.core.domain.validation.Waveform
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.media.RecordedAudio
import com.metoly.metochat.core.model.media.RecordingError
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The shared part of the platform recorders: one recording at a time, input levels sampled ten
 * times per second (shown live and turned into the stored [Waveform]), files in the recordings
 * cache directory. Subclasses only drive the platform recorder.
 */
internal abstract class PollingVoiceRecorder(
    private val files: LocalFileStore,
    private val scope: CoroutineScope,
) : VoiceRecorder {

    /** Extension of the recorded files, without the dot. */
    protected abstract val fileExtension: String

    /** MIME type of the recorded files. */
    protected abstract val mimeType: String

    /** `true` when the user granted microphone access. */
    protected abstract fun hasPermission(): Boolean

    /** Starts recording into [path]. Throws when the recorder cannot start. */
    protected abstract suspend fun startRecorder(path: String)

    /** Input level 0..1 since the previous call. */
    protected abstract fun currentLevel(): Float

    /** Stops recording and finishes the file. Throws when nothing usable was recorded. */
    protected abstract suspend fun stopRecorder()

    /** Stops recording and releases the recorder; the file is deleted afterward. Never throws. */
    protected abstract suspend fun abortRecorder()

    private class Session(val path: String, val startedAt: TimeSource.Monotonic.ValueTimeMark, val samples: MutableList<Float>, val sampler: Job)

    private val log = Logger.withTag("VoiceRecorder")
    private val mutex = Mutex()
    private var session: Session? = null

    private val levelUpdates = MutableSharedFlow<Float>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val levels: Flow<Float> = levelUpdates.asSharedFlow()

    override suspend fun start(): EmptyResult<RecordingError> = mutex.withLock {
        if (!isSupported) return@withLock AppResult.Failure(RecordingError.Unsupported)
        if (!hasPermission()) return@withLock AppResult.Failure(RecordingError.PermissionDenied)
        session?.let { abort(it) }

        val directory = files.recordingsDirectory()
        val path = files.child(directory, "${Uuid.random()}.$fileExtension")
        try {
            files.createDirectory(directory)
            startRecorder(path)
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                abortRecorder()
                files.delete(path)
            }
            throw error
        } catch (error: Exception) {
            log.w(error) { "The recorder could not start" }
            withContext(NonCancellable) {
                abortRecorder()
                files.delete(path)
            }
            return@withLock AppResult.Failure(RecordingError.Failed)
        }

        val samples = ArrayList<Float>()
        val sampler = scope.launch {
            val maxSamples = (MessageLimits.MAX_VOICE_DURATION / SAMPLE_INTERVAL).toInt()
            while (isActive && samples.size < maxSamples) {
                delay(SAMPLE_INTERVAL)
                val level = currentLevel().coerceIn(0f, 1f)
                samples += level
                levelUpdates.tryEmit(level)
            }
        }
        session = Session(path, TimeSource.Monotonic.markNow(), samples, sampler)
        AppResult.Success(Unit)
    }

    override suspend fun stop(): AppResult<RecordedAudio, RecordingError> = mutex.withLock {
        val current = session ?: return@withLock AppResult.Failure(RecordingError.Failed)
        session = null
        // Joined before the samples are read: the sampler is their only writer.
        current.sampler.cancelAndJoin()
        val duration = current.startedAt.elapsedNow().coerceAtMost(MessageLimits.MAX_VOICE_DURATION)
        try {
            stopRecorder()
        } catch (error: CancellationException) {
            withContext(NonCancellable) { files.delete(current.path) }
            throw error
        } catch (error: Exception) {
            // Typical for a recording stopped right after it started (no audio data yet).
            log.w(error) { "The recorder could not finish the file" }
            withContext(NonCancellable) { files.delete(current.path) }
            return@withLock AppResult.Failure(
                if (duration < MessageLimits.MIN_VOICE_DURATION) RecordingError.TooShort else RecordingError.Failed,
            )
        }
        val size = try {
            files.size(current.path)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            0L
        }
        if (size <= 0L) {
            files.delete(current.path)
            return@withLock AppResult.Failure(RecordingError.Failed)
        }
        val name = current.path.substringAfterLast('/').substringAfterLast('\\')
        AppResult.Success(
            RecordedAudio(
                file = LocalFile(uri = current.path, name = name, sizeBytes = size, mimeType = mimeType),
                durationMillis = duration.inWholeMilliseconds,
                waveform = Waveform.fromLevels(current.samples),
            ),
        )
    }

    override suspend fun cancel() {
        mutex.withLock {
            val current = session ?: return@withLock
            session = null
            abort(current)
        }
    }

    override suspend fun discard(recording: RecordedAudio) {
        files.delete(recording.file.uri)
    }

    private suspend fun abort(current: Session) = withContext(NonCancellable) {
        current.sampler.cancelAndJoin()
        abortRecorder()
        files.delete(current.path)
    }

    private companion object {
        val SAMPLE_INTERVAL = 40.milliseconds
    }
}
