@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest

/** An unknown server answer never means "plaintext is fine". */
class GroupEncryptionGateTest {

    private val remote = FakeRemote()
    private var kind: String? = "group"
    private val gate = GroupEncryptionGate(remote, conversationKind = { kind })

    @Test
    fun anEnabledGroupIsCachedForTheSession() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 4)
        assertEquals(GroupSendMode.SealedGroup, gate.sendMode(GROUP))
        assertEquals(GroupSendMode.SealedGroup, gate.sendMode(GROUP))
        assertEquals(1, remote.calls)
    }

    @Test
    fun aDisabledGroupIsRefusedAndNotCachedAcrossRollout() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = false, epoch = 1)
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 2)
        assertEquals(GroupSendMode.SealedGroup, gate.sendMode(GROUP))
        assertEquals(2, remote.calls)
    }

    @Test
    fun aFailedOrMissingGroupStateIsUnknownAndRetried() = runTest {
        remote.failure = IllegalStateException("offline")
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        remote.failure = null
        remote.state = null
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 2)
        assertEquals(GroupSendMode.SealedGroup, gate.sendMode(GROUP))
        assertEquals(3, remote.calls)
    }

    @Test
    fun onlyAKnownDirectChatCanSkipAGroupStateLookup() = runTest {
        kind = "direct"
        assertEquals(GroupSendMode.Direct, gate.sendMode(GROUP))
        assertEquals(0, remote.calls)
        kind = null // Missing local row: could be a group, so fail closed.
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        kind = "future-kind"
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        assertEquals(0, remote.calls)
    }

    @Test
    fun aCancelledLookupPropagatesInsteadOfBecomingAnUnknownAnswer() = runTest {
        remote.failure = CancellationException("cancelled")
        try {
            gate.sendMode(GROUP)
            throw AssertionError("Cancellation must propagate")
        } catch (cancelled: CancellationException) {
            assertEquals("cancelled", cancelled.message)
        }
    }

    @Test
    fun forgettingAnEnabledAnswerAsksAgain() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 1)
        assertEquals(GroupSendMode.SealedGroup, gate.sendMode(GROUP))
        remote.state = GroupEncryptionStateDto(enabled = false, epoch = 2)
        gate.forget(GROUP)
        assertEquals(GroupSendMode.Unavailable, gate.sendMode(GROUP))
        assertEquals(2, remote.calls)
    }

    private class FakeRemote : GroupKeyRemoteDataSource {
        var state: GroupEncryptionStateDto? = null
        var failure: Throwable? = null
        var calls = 0

        override suspend fun fetchState(groupId: String): GroupEncryptionStateDto? {
            calls++
            failure?.let { throw it }
            return state
        }

        override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> = emptyList()

        override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) = Unit

        override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> = emptyList()
    }

    private companion object {
        const val GROUP = "11111111-1111-1111-1111-111111111111"
    }
}
