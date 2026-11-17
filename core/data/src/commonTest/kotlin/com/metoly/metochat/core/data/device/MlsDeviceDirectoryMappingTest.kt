@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The seam between PostgREST rows and the client's models: a wrong answer here becomes a wrong recipient, so unknown states are dropped rather than guessed.
 */
class MlsDeviceDirectoryMappingTest {

    private fun row(
        lifecycle: String = "active",
        fingerprint: String = "SHA256:ABC",
        version: Int = 1,
        deviceId: String = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        ciphersuite: String = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
    ) = MlsDeviceRowDto(
        deviceId = deviceId,
        keyVersion = version,
        ciphersuite = ciphersuite,
        signingKeyFingerprint = fingerprint,
        lifecycle = lifecycle,
        userId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3",
    )

    private fun conversationRow(
        accountId: String = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3",
        deviceId: String = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        version: Int = 1,
        fingerprint: String = "SHA256:ABC",
        ciphersuite: String = DeviceBindingFormat.SUPPORTED_CIPHERSUITES.single(),
        lifecycle: String = "active",
    ) = MlsConversationDeviceRowDto(
        userId = accountId,
        deviceId = deviceId,
        keyVersion = version,
        ciphersuite = ciphersuite,
        signingKeyFingerprint = fingerprint,
        lifecycle = lifecycle,
    )

    private fun historyRow(
        changeKind: String = "approved",
        lifecycle: String = "active",
        fingerprint: String = "SHA256:OLD",
    ) = MlsDeviceHistoryRowDto(
        deviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        keyVersion = 2,
        signingKeyFingerprint = fingerprint,
        lifecycle = lifecycle,
        changeKind = changeKind,
        recordedAt = "2026-11-12T10:00:00Z",
    )

    @Test
    fun aDirectoryRowKeepsItsVersionAndFingerprint() {
        val entry = toDirectoryEntry(row(version = 3))

        assertEquals(3, entry?.version, "the version orders keys and must not be dropped at the seam")
        assertEquals("SHA256:ABC", entry?.binding?.signingKeyFingerprint)
        assertEquals(DeviceLifecycle.Active, entry?.lifecycle)
    }

    @Test
    fun everyDirectoryLifecycleParses() {
        val parsed = listOf("pending_approval", "active", "revoked", "replaced", "legacy_only").map(::parseLifecycle)

        assertEquals(
            listOf(
                DeviceLifecycle.PendingApproval,
                DeviceLifecycle.Active,
                DeviceLifecycle.Revoked,
                DeviceLifecycle.Replaced,
                DeviceLifecycle.LegacyOnly,
            ),
            parsed,
        )
    }

    @Test
    fun anUnknownLifecycleIsDroppedRatherThanGuessed() {
        // Guessing "active" would make an unknown state a sender; guessing "pending" would silently hide a device.
        assertNull(parseLifecycle("quarantined"))
        assertNull(toDirectoryEntry(row(lifecycle = "quarantined")))
    }

    @Test
    fun anUnknownCiphersuiteIsDroppedRatherThanReinterpreted() {
        assertNull(toDirectoryEntry(row(ciphersuite = "MLS_UNKNOWN_SUITE")))
    }

    @Test
    fun anIncompleteRowIsDropped() {
        assertNull(toDirectoryEntry(row(fingerprint = "  ")))
        assertNull(toDirectoryEntry(row(deviceId = "")))
    }

    @Test
    fun aHistoryRowKeepsTheFingerprintItDescribes() {
        val entry = toHistoryEntry(historyRow(fingerprint = "SHA256:PREVIOUS"))

        assertEquals("SHA256:PREVIOUS", entry?.fingerprint, "history rows describe the key at that point, not the current one")
        assertEquals(2, entry?.keyVersion)
        assertEquals(KeyChangeKind.Approved, entry?.kind)
        assertEquals("2026-11-12T10:00:00Z", entry?.recordedAt)
    }

    @Test
    fun aRevocationHistoryEntryExposesTheRevokedDeviceGeneration() {
        val entry = toHistoryEntry(
            historyRow(changeKind = "revoked", lifecycle = "revoked", fingerprint = "SHA256:REVOKED"),
        )

        assertEquals(2, entry?.keyVersion)
        assertEquals("SHA256:REVOKED", entry?.fingerprint)
        assertEquals(DeviceLifecycle.Revoked, entry?.lifecycle)
        assertEquals(KeyChangeKind.Revoked, entry?.kind)
    }

    @Test
    fun everyChangeKindParses() {
        val kinds = listOf("registered", "approved", "revoked", "rotated", "updated").map { toHistoryEntry(historyRow(changeKind = it))?.kind }

        assertEquals(
            listOf(KeyChangeKind.Registered, KeyChangeKind.Approved, KeyChangeKind.Revoked, KeyChangeKind.Rotated, KeyChangeKind.Updated),
            kinds,
        )
    }

    @Test
    fun anUnknownChangeKindOrLifecycleDropsTheRow() {
        assertNull(toHistoryEntry(historyRow(changeKind = "rekeyed")))
        assertNull(toHistoryEntry(historyRow(lifecycle = "quarantined")))
        assertNull(toHistoryEntry(historyRow(fingerprint = "")))
    }

    @Test
    fun aConversationRowKeepsTheIdentityTheCommitPathNeeds() {
        val entry = toConversationDeviceEntry(conversationRow(version = 4, lifecycle = "replaced"))

        assertEquals(4, entry?.keyVersion, "the leaf set picks a generation per device, so it must survive the seam")
        assertEquals(DeviceLifecycle.Replaced, entry?.lifecycle, "non-active rows are projected on purpose")
        assertEquals("SHA256:ABC", entry?.signingKeyFingerprint)
    }

    @Test
    fun anUnreadableConversationRowIsNullSoTheReaderCanRefuse() {
        // Null here is not "skip this device". loadConversationDevices turns the first null into a failed read,
        // because the commit path derives the recipient set from this list and a dropped row would read as a
        // device the directory never had (P03-021a).
        assertNull(toConversationDeviceEntry(conversationRow(lifecycle = "quarantined")))
        assertNull(toConversationDeviceEntry(conversationRow(ciphersuite = "MLS_UNKNOWN_SUITE")))
        assertNull(toConversationDeviceEntry(conversationRow(version = 0)))
        assertNull(toConversationDeviceEntry(conversationRow(accountId = " ")))
        assertNull(toConversationDeviceEntry(conversationRow(deviceId = "")))
        assertNull(toConversationDeviceEntry(conversationRow(fingerprint = "")))
    }
}
