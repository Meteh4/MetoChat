package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMlsRoutingRemoteDataSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class MlsRoutingGateTest {
    private val remote = FakeMlsRoutingRemoteDataSource()
    private val owner = FakeLocalDataOwner("alice")
    private val gate = MlsRoutingGate(remote, owner)

    @Test
    fun `a pending MLS chat stays protected even if a later lookup would be stale`() = runTest {
        remote.protectedConversations += "chat"
        assertEquals(MlsRoutingMode.MlsOnly, gate.mode("chat"))
        remote.protectedConversations.clear()
        remote.failure = IllegalStateException("offline")
        assertEquals(MlsRoutingMode.MlsOnly, gate.mode("chat"))
        assertEquals(listOf("chat"), remote.checked)
    }

    @Test
    fun `a negative lookup is never cached and network failure never permits legacy`() = runTest {
        assertEquals(MlsRoutingMode.Legacy, gate.mode("chat"))
        remote.failure = IllegalStateException("offline")
        assertEquals(MlsRoutingMode.Unavailable, gate.mode("chat"))
        remote.failure = null
        remote.protectedConversations += "chat"
        assertEquals(MlsRoutingMode.MlsOnly, gate.mode("chat"))
        assertEquals(listOf("chat", "chat", "chat"), remote.checked)
    }

    @Test
    fun `batch only accepts a complete answer and retains sticky MLS across stale negatives`() = runTest {
        remote.protectedConversations += "mls"
        assertEquals(mapOf("mls" to MlsRoutingMode.MlsOnly, "legacy" to MlsRoutingMode.Legacy),
            gate.modes(listOf("mls", "legacy", "mls")))
        assertEquals(listOf(listOf("mls", "legacy")), remote.batchRequests)
        remote.protectedConversations.clear()
        assertEquals(mapOf("mls" to MlsRoutingMode.MlsOnly, "legacy" to MlsRoutingMode.Legacy),
            gate.modes(listOf("mls", "legacy")))
        assertEquals(listOf("legacy"), remote.batchRequests.last())
        remote.incompleteBatch = true
        assertEquals(MlsRoutingMode.Unavailable, gate.modes(listOf("legacy", "another"))["legacy"])
        assertEquals(MlsRoutingMode.Unavailable, gate.modes(listOf("legacy", "another"))["another"])
        remote.incompleteBatch = false
        remote.failure = IllegalStateException("offline")
        assertEquals(MlsRoutingMode.Unavailable, gate.modes(listOf("legacy"))["legacy"])
        assertEquals(MlsRoutingMode.MlsOnly, gate.mode("mls"))
    }

    @Test
    fun `batch cannot borrow another account's positive lookup`() = runTest {
        remote.protectedConversations += "mls"
        assertEquals(MlsRoutingMode.MlsOnly, gate.modes(listOf("mls"))["mls"])
        owner.userId.value = "bob"
        remote.protectedConversations.clear()
        assertEquals(MlsRoutingMode.Legacy, gate.modes(listOf("mls"))["mls"])
        owner.userId.value = null
        assertEquals(MlsRoutingMode.Unavailable, gate.modes(listOf("mls"))["mls"])
    }

    @Test
    fun `an owner change cannot reuse the previous account's routing answer`() = runTest {
        remote.protectedConversations += "chat"
        assertEquals(MlsRoutingMode.MlsOnly, gate.mode("chat"))
        owner.userId.value = "bob"
        remote.protectedConversations.clear()
        assertEquals(MlsRoutingMode.Legacy, gate.mode("chat"))
        owner.userId.value = null
        assertEquals(MlsRoutingMode.Unavailable, gate.mode("chat"))
    }
}
