@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.user.DevicePlatform
import com.metoly.metochat.core.model.user.LocalDeviceInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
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
    fun metadataFailureDoesNotCrossIntoNativeDeletion() = runTest {
        val metadata = AdversarialMetadataDao().also { it.failWrites = true }
        val adapter = CountingAdapter()
        val coordinator = coordinator(metadata, adapter)
        val groupId = "group-metadata-failure".encodeToByteArray()

        assertFalse(coordinator.deleteGroupState(groupId))

        assertEquals(emptyList(), adapter.calls)
        assertTrue(coordinator.isDeleted(groupId), "metadata refusal must fail closed")
    }

    @Test
    fun ownerTransitionDuringFenceVerificationDoesNotDeleteThroughTheNewOwner() = runTest {
        val metadata = AdversarialMetadataDao()
        val owner = FakeLocalDataOwner(ownerId)
        val adapter = CountingAdapter()
        metadata.afterPut = { entry ->
            if (entry.name.startsWith("mls_group_deleted:")) owner.userId.value = "owner-b"
        }
        val coordinator = coordinator(metadata, adapter, owner)
        val groupId = "group-owner-transition".encodeToByteArray()

        assertFalse(coordinator.deleteGroupState(groupId))

        assertEquals(emptyList(), adapter.calls)
    }

    @Test
    fun deviceIdentityFailureKeepsTheFenceAndDoesNotCallNative() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata)
        val coordinator = coordinator(metadata, adapter, identity = FailingDeviceIdentity)
        val groupId = "group-device-failure".encodeToByteArray()

        assertFalse(coordinator.deleteGroupState(groupId))

        assertEquals(emptyList(), adapter.calls)
        assertTrue(coordinator.isDeleted(groupId))
    }

    @Test
    fun revocationRejectsAStaleOrForeignDeviceId() = runTest {
        val metadata = FakeMetadataDao()
        val adapter = RecordingAdapter(metadata)
        val coordinator = coordinator(metadata, adapter, identity = OtherDeviceIdentity)

        assertFalse(coordinator.revokeDevice(deviceId))

        assertEquals(emptyList(), adapter.calls)
        assertTrue(metadata.rows.value.isEmpty())
    }

    @Test
    fun ownerGenerationTransitionForTheSameAccountDoesNotCallNative() = runTest {
        val metadata = AdversarialMetadataDao()
        val owner = GenerationOwner(ownerId)
        val adapter = CountingAdapter()
        metadata.afterPut = { entry ->
            if (entry.name.startsWith("mls_group_deleted:")) owner.generation.value++
        }
        val coordinator = coordinator(metadata, adapter, owner = owner)
        val groupId = "group-generation-transition".encodeToByteArray()

        assertFalse(coordinator.deleteGroupState(groupId))

        assertEquals(emptyList(), adapter.calls)
    }

    @Test
    fun revocationMetadataReadFailureDoesNotClaimACompleteSweep() = runTest {
        val metadata = AdversarialMetadataDao()
        val adapter = CountingAdapter()
        val coordinator = coordinator(metadata, adapter)
        assertTrue(coordinator.registerGroup("group-read-failure".encodeToByteArray()))
        metadata.afterPut = { entry ->
            if (entry.name.startsWith("mls_device_revoked:")) metadata.failPrefixReads = true
        }

        assertFalse(coordinator.revokeDevice(deviceId))

        assertEquals(emptyList(), adapter.calls)
        assertEquals("v1", metadata.rows.value["mls_device_revoked:6465766963652d61"])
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

    private fun coordinator(
        metadata: MetadataDao,
        adapter: MlsGroupStateDeletionAdapter,
        owner: LocalDataOwner = FakeLocalDataOwner(ownerId),
        identity: DeviceIdentity = FakeDeviceIdentity,
    ) = MlsGroupStateDeletionCoordinator(
        adapter = adapter,
        metadata = metadata,
        owner = owner,
        identity = identity,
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

private class CountingAdapter(
    private val succeeds: Boolean = true,
) : MlsGroupStateDeletionAdapter {
    val calls = mutableListOf<ByteArray>()

    override suspend fun deleteGroupState(localDeviceId: String, groupId: ByteArray): Boolean {
        calls += groupId.copyOf()
        return succeeds
    }
}

private class AdversarialMetadataDao : MetadataDao {
    val rows = MutableStateFlow<Map<String, String>>(emptyMap())
    var failReads: Boolean = false
    var failPrefixReads: Boolean = false
    var failWrites: Boolean = false
    var afterPut: ((MetadataEntity) -> Unit)? = null

    override suspend fun get(name: String): String? {
        if (failReads) error("metadata read unavailable")
        return rows.value[name]
    }

    override fun observe(name: String): Flow<String?> = rows.map { it[name] }

    override fun observeByPrefix(prefix: String): Flow<List<MetadataEntity>> = flow {
        if (failPrefixReads) error("metadata prefix read unavailable")
        emit(
            rows.value.filterKeys { it.startsWith(prefix) }
                .toSortedMap()
                .map { (name, value) -> MetadataEntity(name, value) },
        )
    }

    override suspend fun put(entry: MetadataEntity) {
        if (failWrites) error("metadata write unavailable")
        rows.value = rows.value + (entry.name to entry.value)
        afterPut?.invoke(entry)
    }

    override suspend fun delete(name: String) {
        rows.value = rows.value - name
    }
}

private object FakeDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-a",
        deviceName = "test-device",
        platform = DevicePlatform.ANDROID,
    )
}

private object FailingDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo =
        error("device identity unavailable")
}

private object OtherDeviceIdentity : DeviceIdentity {
    override fun deviceInfo(): LocalDeviceInfo = LocalDeviceInfo(
        deviceId = "device-b",
        deviceName = "other-device",
        platform = DevicePlatform.ANDROID,
    )
}

private class GenerationOwner(initialOwner: String) : LocalDataOwner {
    override val userId = MutableStateFlow<String?>(initialOwner)
    override val generation = MutableStateFlow(0L)
}
