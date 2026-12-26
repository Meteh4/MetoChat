@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.connectivity

import com.metoly.metochat.core.network.realtime.RealtimeConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class RealtimeLiveUpdatesRepositoryTest {

    private class FakeRealtimeConnection : RealtimeConnection {
        var reconnects = 0
        override fun reconnect() {
            reconnects++
        }
    }

    private class FakeNetworkMonitor(online: Boolean) : NetworkMonitor {
        override val isOnline = MutableStateFlow(online)
    }

    private val connection = FakeRealtimeConnection()
    private val network = FakeNetworkMonitor(online = true)
    private val time = TestTimeSource()

    private fun TestScope.repository() = RealtimeLiveUpdatesRepository(
        connection = connection,
        monitor = network,
        scope = backgroundScope,
        timeSource = time,
        reconnectAfter = 10.seconds,
    ).also { runCurrent() }

    @Test
    fun returningAfterALongBackgroundReconnects() = runTest {
        val repository = repository()

        repository.setAppInForeground(false)
        time += 11.seconds
        repository.setAppInForeground(true)

        assertEquals(1, connection.reconnects)
    }

    @Test
    fun aShortBackgroundKeepsTheSocket() = runTest {
        val repository = repository()

        repository.setAppInForeground(false)
        time += 3.seconds
        repository.setAppInForeground(true)

        assertEquals(0, connection.reconnects)
    }

    @Test
    fun theFirstForegroundDoesNotReconnect() = runTest {
        repository().setAppInForeground(true)

        assertEquals(0, connection.reconnects)
    }

    @Test
    fun backgroundTimeCountsFromTheFirstReport() = runTest {
        val repository = repository()

        repository.setAppInForeground(false)
        time += 8.seconds
        repository.setAppInForeground(false)
        time += 3.seconds
        repository.setAppInForeground(true)

        assertEquals(1, connection.reconnects)
    }

    @Test
    fun returningOfflineLeavesReconnectingToTheNetwork() = runTest {
        val repository = repository()
        network.isOnline.value = false
        runCurrent()

        repository.setAppInForeground(false)
        time += 30.seconds
        repository.setAppInForeground(true)
        assertEquals(0, connection.reconnects)

        network.isOnline.value = true
        runCurrent()
        assertEquals(1, connection.reconnects)
    }

    @Test
    fun theNetworkComingBackReconnectsOncePerReturn() = runTest {
        repository()

        network.isOnline.value = false
        runCurrent()
        network.isOnline.value = true
        runCurrent()
        network.isOnline.value = false
        runCurrent()
        network.isOnline.value = true
        runCurrent()

        assertEquals(2, connection.reconnects)
    }

    @Test
    fun beingOnlineFromTheStartDoesNotReconnect() = runTest {
        repository()

        assertEquals(0, connection.reconnects)
    }

    @Test
    fun aProcessWithoutAScreenCountsAsBackground() = runTest {
        // A push can start this process while the app is closed; the notification it carries must be
        // shown, so "no screen yet" has to mean background (ADR 0013).
        assertFalse(repository().isAppInForeground.value)
    }

    @Test
    fun theShellReportsTheForeground() = runTest {
        val repository = repository()

        repository.setAppInForeground(true)

        assertTrue(repository.isAppInForeground.value)
    }
}
