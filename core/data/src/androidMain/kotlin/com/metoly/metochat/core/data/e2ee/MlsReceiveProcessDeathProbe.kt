@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.database.dao.MlsCommitJournalDao
import com.metoly.metochat.core.database.dao.MlsDedupeMarkerDao
import com.metoly.metochat.core.database.dao.MlsIncomingEventDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.mp.KoinPlatform

/**
 * Test-only Android process-death probe for the provider-backed recovery boundary.
 *
 * This is deliberately not a sender API and is never called by the production receive path. It
 * writes a real owner/device-scoped Room journal row and a real protected receive-fence record
 * through [MlsStoragePrimitives], then lets the debug Activity terminate the application process.
 * The next application process is recovered by the production
 * [MlsReceiveRecoverySupervisor], [AndroidMlsProviderStateReaderFactory], and native recovery
 * binding. The probe is useful because a random `am force-stop` cannot prove which commit boundary
 * was interrupted.
 *
 * The fixture represents the authenticated journal/provider boundary; native OpenMLS receive
 * processing is covered separately by the Rust tests and the packaged native binding smoke test.
 */
public object MlsReceiveProcessDeathProbe {

    /** Creates a prepared journal and either the authenticated pre- or post-state fence. */
    public suspend fun stage(runId: String, mode: String): String = withContext(Dispatchers.IO) {
        require(runId.matches(RUN_ID_PATTERN)) { "invalid process-death run id" }
        require(mode == MODE_PRE || mode == MODE_POST) { "invalid process-death mode" }

        val koin = KoinPlatform.getKoin()
        val crypto = koin.get<CryptoPlatform>()
        val (_, deviceId) = authenticatedBinding(koin)
        // The fixture is allowed to provision the normal protected-record root for a first-run
        // authenticated account; it never substitutes a plaintext/file fallback.
        val masterKeyState = koin.get<ProtectedRecordStore>().ensureMasterKey()
        check(masterKeyState == null) { "protected record root unavailable: $masterKeyState" }
        val groupId = groupId(crypto, runId)
        val canonicalId = canonicalId(runId)
        val ciphertext = "process-death-fixture:$runId".encodeToByteArray()
        val authenticatedData = "MetoChat process-death fixture".encodeToByteArray()
        val contentDigest = digest(crypto, ciphertext)
        val preDigest = digest(crypto, "pre:$runId".encodeToByteArray())
        val postDigest = digest(crypto, "post:$runId".encodeToByteArray())

        val request = MlsAtomicCommitRequest(
            localDeviceId = deviceId,
            groupId = groupId,
            serializedGroupState = MlsSerializedGroupState(fenceMarker(mode, postDigest)),
            canonicalMessage = MlsCanonicalMessageRecord(
                conversationId = "process-death-fixture",
                canonicalId = canonicalId,
                eventKind = "application",
                epoch = 1L,
                groupId = groupId,
                ciphertext = ciphertext,
                authenticatedData = authenticatedData,
            ),
            dedupeMarker = MlsDedupeMarker(
                canonicalId = canonicalId,
                groupId = groupId,
                digest = contentDigest,
            ),
        )
        val prepared = koin.get<MlsCrashRecoveryCoordinator>().prepareReceive(request, preDigest, postDigest)
        check(prepared == MlsJournalMutation.Applied) { "journal prepare refused: $prepared" }

        val markerDigest = if (mode == MODE_PRE) preDigest else postDigest
        val marker = fenceMarker(mode, markerDigest)
        val written = koin.get<MlsStoragePrimitives>().write(
            RECEIVE_FENCE_LABEL.encodeToByteArray(),
            scopedStorageKey(deviceId, providerFenceKey(groupId)),
            marker,
        )
        check(written == MlsStorageMutation.Applied) { "provider fence write refused: $written" }

        "STAGED;mode=$mode;canonical=$canonicalId"
    }

    /** Reads production startup recovery results and the durable Room/provider rows after restart. */
    public suspend fun recover(runId: String): String = withContext(Dispatchers.IO) {
        require(runId.matches(RUN_ID_PATTERN)) { "invalid process-death run id" }

        val koin = KoinPlatform.getKoin()
        val crypto = koin.get<CryptoPlatform>()
        val (ownerId, deviceId) = authenticatedBinding(koin)
        val groupId = groupId(crypto, runId)
        val canonicalId = canonicalId(runId)
        val startup = koin.get<MlsReceiveRecoveryStartup>()
        val state = withTimeout(20_000L) {
            startup.state.first { current ->
                current is MlsStartupRecoveryState.Ready ||
                    current is MlsStartupRecoveryState.Blocked ||
                    current is MlsStartupRecoveryState.JournalUnavailable ||
                    current is MlsStartupRecoveryState.ProviderUnavailable ||
                    current is MlsStartupRecoveryState.Failed
            }
        }
        val provider = koin.get<MlsProviderStateReaderFactory>().open(ownerId, deviceId)
        val providerState = if (provider == null) {
            "unavailable"
        } else {
            when (val read = provider.read(deviceId, groupId)) {
                MlsProviderStateRead.Missing -> "missing"
                MlsProviderStateRead.Unavailable -> "unavailable"
                is MlsProviderStateRead.Available -> {
                    val observedDigest = read.copyStateDigest()
                    when {
                        observedDigest.contentEquals(digest(crypto, "pre:$runId".encodeToByteArray())) -> "pre"
                        observedDigest.contentEquals(digest(crypto, "post:$runId".encodeToByteArray())) -> "post"
                        else -> "diverged"
                    }
                }
            }
        }
        val pending = koin.get<MlsCommitJournalDao>().find(ownerId, deviceId, groupId, canonicalId).size
        val events = koin.get<MlsIncomingEventDao>().find(ownerId, groupId, canonicalId).size
        val dedupe = koin.get<MlsDedupeMarkerDao>().find(ownerId, groupId, canonicalId).size
        val recoveryCounts = when (state) {
            is MlsStartupRecoveryState.Ready ->
                "repaired=${state.repaired};rolledBack=${state.rolledBack}"
            else -> "repaired=-1;rolledBack=-1"
        }

        "RECOVERED;state=${stateName(state)};$recoveryCounts;provider=$providerState;pending=$pending;events=$events;dedupe=$dedupe"
    }

    private suspend fun authenticatedBinding(koin: org.koin.core.Koin): Pair<String, String> {
        val owner = koin.get<LocalDataOwner>()
        val ownerId = withTimeout(15_000L) {
            owner.userId.first { value -> !value.isNullOrBlank() }
        } ?: error("no authenticated owner")
        val deviceId = withContext(Dispatchers.IO) { koin.get<DeviceIdentity>().deviceInfo().deviceId }
        check(deviceId.isNotBlank()) { "empty device id" }
        return ownerId to deviceId
    }

    private fun stateName(state: MlsStartupRecoveryState): String = when (state) {
        MlsStartupRecoveryState.NotStarted -> "NotStarted"
        MlsStartupRecoveryState.Running -> "Running"
        is MlsStartupRecoveryState.Ready -> "Ready"
        is MlsStartupRecoveryState.Blocked -> "Blocked"
        MlsStartupRecoveryState.JournalUnavailable -> "JournalUnavailable"
        MlsStartupRecoveryState.ProviderUnavailable -> "ProviderUnavailable"
        MlsStartupRecoveryState.Failed -> "Failed"
    }

    private fun groupId(crypto: CryptoPlatform, runId: String): ByteArray =
        digest(crypto, "group:$runId".encodeToByteArray())

    private fun digest(crypto: CryptoPlatform, bytes: ByteArray): ByteArray =
        crypto.sha256Hex(bytes).chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun canonicalId(runId: String): String = "mls-process-death-$runId"

    private const val MODE_PRE = "pre"
    private const val MODE_POST = "post"
    private const val RECEIVE_FENCE_LABEL = "MetoChatReceiveFence"
    private const val PROVIDER_STORAGE_VERSION: Byte = 1
    private val RUN_ID_PATTERN = Regex("[a-z0-9-]{8,64}")

    private fun providerFenceKey(groupId: ByteArray): ByteArray =
        groupId + byteArrayOf(0, PROVIDER_STORAGE_VERSION)

    private fun scopedStorageKey(deviceId: String, key: ByteArray): ByteArray {
        val device = deviceId.encodeToByteArray()
        require(device.isNotEmpty() && device.size <= 128 && key.size <= (1 shl 20))
        return byteArrayOf(1) +
            byteArrayOf((device.size ushr 8).toByte(), device.size.toByte()) + device +
            byteArrayOf(
                (key.size ushr 24).toByte(),
                (key.size ushr 16).toByte(),
                (key.size ushr 8).toByte(),
                key.size.toByte(),
            ) + key
    }

    private fun fenceMarker(mode: String, digest: ByteArray): ByteArray {
        val phase: Byte = if (mode == MODE_PRE) 0 else 2
        return byteArrayOf(1, phase) + digest
    }
}
