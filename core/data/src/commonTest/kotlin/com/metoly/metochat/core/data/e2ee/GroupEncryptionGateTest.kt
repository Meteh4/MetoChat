@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The rollout switch (ADR 0057): a group is encrypted only when the server says so, and a failed
 * or missing answer must never be remembered as "plaintext is fine".
 */
class GroupEncryptionGateTest {

    private val remote = FakeRemote()
    private val gate = GroupEncryptionGate(remote)

    @Test
    fun onlyADefiniteAnswerIsCached() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 4)
        assertTrue(gate.isEnabled(GROUP))
        assertTrue(gate.isEnabled(GROUP))
        assertTrue(remote.calls == 1)
    }

    @Test
    fun aDisabledGroupStaysOnTheLegacyPath() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = false, epoch = 1)
        assertFalse(gate.isEnabled(GROUP))
        assertTrue(remote.calls == 1)
    }

    @Test
    fun aNetworkFailureIsNotRememberedAndNeverEnables() = runTest {
        remote.failure = IllegalStateException("offline")
        assertFalse(gate.isEnabled(GROUP))
        remote.failure = null
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 2)
        assertTrue(gate.isEnabled(GROUP))
        assertTrue(remote.calls == 2)
    }

    @Test
    fun aGroupTheCallerCannotSeeIsNotEnabled() = runTest {
        remote.state = null
        assertFalse(gate.isEnabled(GROUP))
        assertNull(gate.state(GROUP))
        assertFalse(gate.isEnabled(""))
    }

    @Test
    fun forgettingAnAnswerAsksAgain() = runTest {
        remote.state = GroupEncryptionStateDto(enabled = true, epoch = 1)
        assertTrue(gate.isEnabled(GROUP))
        remote.state = GroupEncryptionStateDto(enabled = false, epoch = 2)
        gate.forget(GROUP)
        assertFalse(gate.isEnabled(GROUP))
        assertTrue(remote.calls == 2)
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
