@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.media

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.message.FakeLocalFileStore
import com.metoly.metochat.core.data.message.FakeMediaRemoteDataSource
import com.metoly.metochat.core.network.media.MediaRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseMediaPlaybackUrlTest {
    private val remote = SigningRemote()

    private fun TestScope.repository() = SupabaseMediaRepository(
        remote = remote,
        files = FakeLocalFileStore(),
        clock = object : Clock {
            override fun now(): Instant = Instant.fromEpochSeconds(100)
        },
        crypto = CryptoPlatform(),
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )

    @Test
    fun rejectedCachedUrlIsRefreshedAndTheNewUrlIsCached() = runTest {
        val repository = repository()
        assertEquals(AppResult.Success("url-1"), repository.playbackUrl("clip"))
        assertEquals(AppResult.Success("url-1"), repository.playbackUrl("clip"))
        assertEquals(AppResult.Success("url-2"), repository.playbackUrl("clip", forceRefresh = true))
        assertEquals(AppResult.Success("url-2"), repository.playbackUrl("clip"))
        assertEquals(2, remote.requests)
    }

    @Test
    fun failedRefreshDoesNotReturnTheRejectedUrlOnLaterRequests() = runTest {
        val repository = repository()
        assertEquals(AppResult.Success("url-1"), repository.playbackUrl("clip"))
        remote.fail = true
        assertTrue(repository.playbackUrl("clip", forceRefresh = true) is AppResult.Failure)
        remote.fail = false
        assertEquals(AppResult.Success("url-3"), repository.playbackUrl("clip"))
    }

    @Test
    fun cancellingASigningRequestDoesNotBlockTheNextRequest() = runTest {
        val repository = repository()
        remote.firstGate = CompletableDeferred()
        val first = async { repository.playbackUrl("clip") }
        runCurrent()
        assertEquals(1, remote.requests)
        first.cancelAndJoin()
        assertEquals(AppResult.Success("url-2"), repository.playbackUrl("clip"))
        assertEquals(2, remote.requests)
    }

    @Test
    fun refreshWaitsForAnOlderRequestAndCannotBeOverwrittenByIt() = runTest {
        val repository = repository()
        val gate = CompletableDeferred<Unit>()
        remote.firstGate = gate
        val first = async { repository.playbackUrl("clip") }
        runCurrent()
        val refresh = async { repository.playbackUrl("clip", forceRefresh = true) }
        runCurrent()
        assertEquals(1, remote.requests)
        gate.complete(Unit)
        assertEquals(AppResult.Success("url-1"), first.await())
        assertEquals(AppResult.Success("url-2"), refresh.await())
        assertEquals(AppResult.Success("url-2"), repository.playbackUrl("clip"))
        assertEquals(2, remote.requests)
    }
}

private class SigningRemote : MediaRemoteDataSource by FakeMediaRemoteDataSource() {
    var requests = 0
    var firstGate: CompletableDeferred<Unit>? = null
    var fail = false

    override suspend fun signedUrl(path: String, expiresIn: Duration): String {
        requests += 1
        val number = requests
        if (number == 1) firstGate?.await()
        if (fail) error("Signing failed")
        return "url-$number"
    }
}
