@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

class MlsGroupStateDeletionTest {

    private val ownerId = "owner-a"
    private val deviceId = "device-a"

    @Test
    fun tombstoneIsDurableBeforeTheNativeDeleteAndBlocksRegistration() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata)
        val coordinator = coordinator(metadata, adapter)
        val groupId = "group-a".encodeToByteArray()

        assertTrue(coordinator.registerGroup(groupId))
        assertTrue(coordinator.deleteGroupState(groupId))

        assertTrue(adapter.sawTombstoneAtCall)
        assertEquals("v1", metadata.get("mls_group_deleted:67726f75702d61"))
        assertTrue(coordinator.isDeleted(groupId))
        assertFalse(coordinator.registerGroup(groupId), "a stale directory row cannot re-register a retired GroupId")
    }

    @Test
    fun anAdapterFailureKeepsTheNegativeFence() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata, succeeds = false)
        val coordinator = coordinator(metadata, adapter)
        val groupId = "group-b".encodeToByteArray()

        assertFalse(coordinator.deleteGroupState(groupId))

        assertTrue(coordinator.isDeleted(groupId))
        assertEquals(1, adapter.calls.size)
        assertFalse(coordinator.registerGroup(groupId))
    }

    @Test
    fun revocationDeletesEveryDurablyKnownGroupWithoutSecretEnumeration() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata)
        val coordinator = coordinator(metadata, adapter)
        val first = "group-c".encodeToByteArray()
        val second = "group-d".encodeToByteArray()
        coordinator.registerGroup(first)
        coordinator.registerGroup(second)

        assertTrue(coordinator.revokeDevice(deviceId))

        assertEquals(setOf(first.toList(), second.toList()), adapter.calls.map { it.toList() }.toSet())
        assertEquals("v1", metadata.get("mls_device_revoked:6465766963652d61"))
        assertTrue(coordinator.isDeviceRevoked(deviceId))
    }

    @Test
    fun aRevokedDeviceCannotRegisterAGroupFromAStaleDirectoryRow() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata)
        val coordinator = coordinator(metadata, adapter)
        assertTrue(coordinator.registerGroup("group-before-revocation".encodeToByteArray()))

        assertTrue(coordinator.revokeDevice(deviceId))
        assertFalse(coordinator.registerGroup("group-from-stale-row".encodeToByteArray()))
        assertTrue(coordinator.isDeviceRevoked(deviceId))
    }

    @Test
    fun persistedKnownGroupsAreSweptAfterCoordinatorRecreation() = runTest {
        val metadata = FakeMetadataDao()
        val firstAdapter = RecordingAdapter(metadata)
        val firstCoordinator = coordinator(metadata, firstAdapter)
        val groupId = "group-persisted".encodeToByteArray()
        assertTrue(firstCoordinator.registerGroup(groupId))

        val retryAdapter = RecordingAdapter(metadata)
        val restarted = coordinator(metadata, retryAdapter)
        assertTrue(restarted.revokeDevice(deviceId))

        assertEquals(listOf(groupId.toList()), retryAdapter.calls.map { it.toList() })
        assertTrue(restarted.isDeleted(groupId))
    }

    private fun coordinator(metadata: FakeMetadataDao, adapter: RecordingAdapter) =
        MlsGroupStateDeletionCoordinator(
            adapter = adapter,
            metadata = metadata,
            owner = FakeLocalDataOwner(ownerId),
            identity = FakeDeviceIdentity,
            ioDispatcher = Dispatchers.Unconfined,
        )
}

private class RecordingAdapter(
    private val metadata: FakeMetadataDao,
    private val succeeds: Boolean = true,
) : MlsGroupStateDeletionAdapter {
    val calls = mutableListOf<ByteArray>()
    var sawTombstoneAtCall: Boolean = false

    override suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean {
        calls += groupId.copyOf()
        sawTombstoneAtCall = metadata.rows.value.keys.any { it.startsWith("mls_group_deleted:") }
        return succeeds
    }
}

private object FakeDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
}
