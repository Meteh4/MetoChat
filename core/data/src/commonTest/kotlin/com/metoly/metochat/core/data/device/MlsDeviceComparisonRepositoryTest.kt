@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The chat's MLS safety numbers compare the current local leaf with peer leaves the RLS policy permits. */
class MlsDeviceComparisonRepositoryTest {

    private val localAccount = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3"
    private val peerAccount = "12345678-1234-4234-8234-123456789abc"
    private val localDevice = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5"
    private val peerA = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"
    private val peerB = "aa8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d"

    private class FakeSource(
        private val rowsByAccount: Map<String, List<DeviceDirectoryEntry>>,
        private val errorsByAccount: Map<String, String> = emptyMap(),
    ) : MlsDeviceDirectorySource {
        val requestedAccounts = mutableListOf<String>()

        override suspend fun loadDirectory(accountId: String): AppResult<List<DeviceDirectoryEntry>, String> {
            requestedAccounts += accountId
            errorsByAccount[accountId]?.let { return AppResult.Failure(it) }
            return AppResult.Success(rowsByAccount[accountId].orEmpty())
        }

        override suspend fun loadHistory(deviceId: String): AppResult<List<DeviceKeyHistoryEntry>, String> =
            AppResult.Success(emptyList())
    }

    private fun entry(
        deviceId: String,
        fingerprint: String,
        lifecycle: DeviceLifecycle = DeviceLifecycle.Active,
        version: Int = 1,
    ) = DeviceDirectoryEntry(
        binding = DeviceBinding(deviceId, fingerprint),
        lifecycle = lifecycle,
        version = version,
        ciphersuite = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
    )

    private fun repository(
        source: FakeSource,
        owner: String? = localAccount,
        current: String? = localDevice,
    ) = SupabaseMlsDeviceComparisonRepository(
        source = source,
        ownerAccountId = { owner },
        currentDeviceId = { current },
        crypto = CryptoPlatform(),
    )

    @Test
    fun comparisonsAreBuiltForEveryActivePeerDeviceInStableOrder() = runTest {
        val local = entry(localDevice, "SHA256:LOCAL", version = 4)
        val source = FakeSource(
            mapOf(
                localAccount to listOf(local),
                peerAccount to listOf(entry(peerB, "SHA256:B"), entry(peerA, "SHA256:A")),
            ),
        )

        val result = repository(source).compareWith(peerAccount)

        assertTrue(result is AppResult.Success)
        val comparisons = (result as AppResult.Success).data
        assertEquals(listOf(peerA, peerB), comparisons.map { it.peerDeviceId })
        assertEquals(listOf(localAccount, peerAccount), source.requestedAccounts)
        assertTrue(comparisons.all { it.localDeviceId == localDevice && it.localKeyVersion == 4 })
        assertTrue(comparisons.all { it.safetyNumber.length == 71 && it.safetyNumber.count { char -> char == ' ' } == 11 })
    }

    @Test
    fun pendingAndRevokedPeerDevicesAreNotComparisonTargets() = runTest {
        val source = FakeSource(
            mapOf(
                localAccount to listOf(entry(localDevice, "SHA256:LOCAL")),
                peerAccount to listOf(
                    entry(peerA, "SHA256:PENDING", DeviceLifecycle.PendingApproval),
                    entry(peerB, "SHA256:REVOKED", DeviceLifecycle.Revoked),
                ),
            ),
        )

        val result = repository(source).compareWith(peerAccount)

        assertTrue(result is AppResult.Success)
        assertTrue((result as AppResult.Success).data.isEmpty())
    }

    @Test
    fun anActiveLocalDeviceWithNoActivePeerDeviceReturnsNoComparisons() = runTest {
        val source = FakeSource(
            mapOf(
                localAccount to listOf(entry(localDevice, "SHA256:LOCAL")),
                peerAccount to listOf(entry(peerA, "SHA256:INACTIVE", DeviceLifecycle.Revoked)),
            ),
        )

        val result = repository(source).compareWith(peerAccount)

        assertTrue(result is AppResult.Success)
        assertTrue((result as AppResult.Success).data.isEmpty())
    }

    @Test
    fun aNonActiveCurrentInstallationCannotOfferAComparison() = runTest {
        val source = FakeSource(mapOf(localAccount to listOf(entry(localDevice, "SHA256:LOCAL", DeviceLifecycle.PendingApproval))))

        val result = repository(source).compareWith(peerAccount)

        assertTrue(result is AppResult.Failure)
        assertEquals("Current device has no active MLS credential", (result as AppResult.Failure).error)
        assertEquals(listOf(localAccount), source.requestedAccounts)
    }

    @Test
    fun peerReadFailureIsReturnedWithoutAnEmptySuccess() = runTest {
        val source = FakeSource(
            rowsByAccount = mapOf(localAccount to listOf(entry(localDevice, "SHA256:LOCAL"))),
            errorsByAccount = mapOf(peerAccount to "peer read denied"),
        )

        val result = repository(source).compareWith(peerAccount)

        assertTrue(result is AppResult.Failure)
        assertEquals("peer read denied", (result as AppResult.Failure).error)
    }

    @Test
    fun anUnauthenticatedOrSameAccountComparisonDoesNotQueryTheDirectory() = runTest {
        val unauthenticated = FakeSource(emptyMap())
        val noOwnerResult = repository(unauthenticated, owner = null).compareWith(peerAccount)
        assertTrue(noOwnerResult is AppResult.Failure)
        assertTrue(unauthenticated.requestedAccounts.isEmpty())

        val selfResult = repository(unauthenticated).compareWith(localAccount)
        assertTrue(selfResult is AppResult.Failure)
        assertTrue(unauthenticated.requestedAccounts.isEmpty())
    }

    @Test
    fun missingCurrentDeviceIdentityDoesNotReadTheDirectory() = runTest {
        val source = FakeSource(emptyMap())

        val result = repository(source, current = null).compareWith(peerAccount)

        assertFalse(result is AppResult.Success)
        assertTrue(source.requestedAccounts.isEmpty())
    }
}
