@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.model.media.MediaSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * The age bound on the decrypted copies in the cache (P06-017).
 *
 * Every case here is decided by the times a test states, never by a clock or a scheduler: the sweep is a pure function of
 * the entries and a cutoff, and the one case that is not (the download that triggers it) fixes the clock by hand.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DecryptedCopySweepTest {

    private val log = Logger.withTag("DecryptedCopiesTest")

    @Test
    fun aCopyLastWrittenBeforeTheCutoffIsDeleted() = runTest {
        val files = FakeLocalFileStore()
        val expired = files.seed("cache/downloads/conv-1_photo.png/photo.png", writtenAtMillis = 1_000L)

        val deleted = files.evictDecryptedCopiesOlderThan(cutoffMillis = 2_000L, log = log)

        assertEquals(1, deleted)
        assertTrue(expired !in files.files, "the expired copy is still on the device: ${files.files.keys}")
    }

    @Test
    fun aCopyLastWrittenAtTheCutoffStays() = runTest {
        val files = FakeLocalFileStore()
        val boundary = files.seed("cache/downloads/conv-1_photo.png/photo.png", writtenAtMillis = 2_000L)

        val deleted = files.evictDecryptedCopiesOlderThan(cutoffMillis = 2_000L, log = log)

        assertEquals(0, deleted)
        assertTrue(boundary in files.files, "a copy exactly at the cutoff was deleted: ${files.files.keys}")
    }

    @Test
    fun anEntryWithOneFreshFileSurvives() = runTest {
        // A sealed download leaves a partial beside its target; the entry is the unit, so a fresh write inside it keeps the
        // whole entry — deleting half of one is how a later read finds a file that looks complete.
        val files = FakeLocalFileStore()
        val target = files.seed("cache/downloads/conv-1_photo.png/photo.png", writtenAtMillis = 1_000L)
        val partial = files.seed("cache/downloads/conv-1_photo.png/photo.png.partial", writtenAtMillis = 5_000L)

        val deleted = files.evictDecryptedCopiesOlderThan(cutoffMillis = 2_000L, log = log)

        assertEquals(0, deleted)
        assertTrue(target in files.files && partial in files.files, "a half-written entry was evicted: ${files.files.keys}")
    }

    @Test
    fun aCopyThatCannotBeDatedIsNeverDeleted() = runTest {
        val files = FakeLocalFileStore()
        val undated = files.seed("cache/downloads/conv-1_photo.png/photo.png", writtenAtMillis = null)

        val deleted = files.evictDecryptedCopiesOlderThan(cutoffMillis = Long.MAX_VALUE, log = log)

        assertEquals(0, deleted)
        assertTrue(undated in files.files, "a copy nobody could date was deleted: ${files.files.keys}")
    }

    @Test
    fun aCacheThatDoesNotExistIsNotAnError() = runTest {
        val files = FakeLocalFileStore()

        assertEquals(0, files.evictDecryptedCopiesOlderThan(cutoffMillis = 2_000L, log = log))
    }

    @Test
    fun thePersistentMediaDirectoryIsNotSwept() = runTest {
        // What was downloaded on purpose survives the OS clearing caches, and it must survive this too: only the cache the
        // app renders into has an age.
        val files = FakeLocalFileStore()
        val kept = files.seed("files/media/conv-1_photo.png/photo.png", writtenAtMillis = 1_000L)

        val deleted = files.evictDecryptedCopiesOlderThan(cutoffMillis = 2_000L, log = log)

        assertEquals(0, deleted)
        assertTrue(kept in files.files, "the persistent media directory was swept: ${files.files.keys}")
    }

    @Test
    fun downloadingSweepsTheCacheItWritesTo() = runTest {
        // The wiring, not the policy: a device that stays signed in never signs out and never frees space, so the only
        // moment it can pay for retention is the moment it writes to the cache.
        val files = FakeLocalFileStore()
        val expired = files.seed("cache/downloads/conv-1_old.png/photo.png", writtenAtMillis = 0L)
        val remote = FakeMediaRemoteDataSource()
        remote.objects["conv-1/new.png"] = byteArrayOf(7, 7)
        val clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochMilliseconds(DecryptedCopyRetention.MAX_AGE.inWholeMilliseconds * 2)
        }
        val repository = SupabaseMediaRepository(
            remote = remote,
            files = files,
            clock = clock,
            crypto = CryptoPlatform(),
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        val loaded = repository.loadImageBytes(MediaSource.Remote(path = "conv-1/new.png"))

        assertTrue(loaded is AppResult.Success, "the download failed: $loaded")
        assertTrue(expired !in files.files, "an expired copy survived a download: ${files.files.keys}")
    }

    private fun FakeLocalFileStore.seed(path: String, writtenAtMillis: Long?): String {
        files[path] = byteArrayOf(1, 2, 3)
        if (writtenAtMillis != null) modifiedAtMillis[path] = writtenAtMillis
        return path
    }
}
