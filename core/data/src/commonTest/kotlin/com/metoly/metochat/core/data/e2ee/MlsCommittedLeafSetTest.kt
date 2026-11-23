@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.device.DeviceLifecycle
import com.metoly.metochat.core.data.device.MlsConversationDeviceEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MlsCommittedLeafSetTest {

    @Test
    fun nativeOwnerOnlyTreeMatchesTheApprovedDirectory() {
        val checkpoint = resolveCommittedLeafSet(
            directory = listOf(active("account-a", "device-a")),
            native = native(0, leaf("account-a", "device-a")),
        )

        assertEquals(listOf("device-a"), checkpoint?.leaves?.map { it.deviceId })
        assertFalse(checkpoint?.hasCredentialReview() == true)
    }

    @Test
    fun nativeTreeMustContainEveryApprovedDeviceAndItsCurrentCredential() {
        val directory = listOf(
            active("account-a", "device-a"),
            active("account-b", "device-b"),
            active("account-c", "device-c"),
        )
        val checkpoint = resolveCommittedLeafSet(
            directory = directory,
            native = native(
                4,
                leaf("account-a", "device-a"),
                leaf("account-b", "device-b"),
                leaf("account-c", "device-c"),
            ),
        )

        assertEquals(listOf("device-a", "device-b", "device-c"), checkpoint?.leaves?.map { it.deviceId })
        assertEquals(4L, checkpoint?.epoch)
        assertNull(
            resolveCommittedLeafSet(
                directory = directory,
                native = native(
                    4,
                    leaf("account-a", "device-a"),
                    leaf("account-b", "device-b"),
                ),
            ),
        )
    }

    @Test
    fun pendingRevokedReplacedAndLegacyRowsCannotAuthorizeNativeLeaves() {
        val native = native(2, leaf("account-a", "device-a"), leaf("account-b", "device-b"))
        for (lifecycle in listOf(
            DeviceLifecycle.PendingApproval,
            DeviceLifecycle.Revoked,
            DeviceLifecycle.Replaced,
            DeviceLifecycle.LegacyOnly,
        )) {
            assertNull(
                resolveCommittedLeafSet(
                    directory = listOf(
                        active("account-a", "device-a"),
                        active("account-b", "device-b").copy(lifecycle = lifecycle),
                    ),
                    native = native,
                ),
            )
        }
    }

    @Test
    fun changedFingerprintOrKeyGenerationFailsClosed() {
        val directory = listOf(active("account-a", "device-a"))
        assertNull(
            resolveCommittedLeafSet(
                directory = directory,
                native = native(
                    0,
                    MlsCommittedLeaf("account-a", "device-a", 2, "fingerprint-device-a-v2"),
                ),
            ),
        )
        assertNull(
            resolveCommittedLeafSet(
                directory = directory,
                native = native(
                    0,
                    MlsCommittedLeaf("account-a", "device-a", 1, "unapproved-fingerprint"),
                ),
            ),
        )
    }

    @Test
    fun credentialReviewIsCarriedSeparatelySoCallerCanRefuseEncryption() {
        val checkpoint = resolveCommittedLeafSet(
            directory = listOf(active("account-a", "device-a")),
            native = native(0, leaf("account-a", "device-a")),
            credentialReviewDeviceIds = setOf("device-a"),
        )

        val resolved = checkNotNull(checkpoint)
        assertTrue(resolved.hasCredentialReview())
        assertEquals(setOf("device-a"), resolved.credentialReviewDeviceIds)
    }

    @Test
    fun malformedNativeLeafSetIsRejected() {
        assertNull(MlsNativeCommittedLeafSetCodec.parse(byteArrayOf(1, 0, 0, 0)))
    }

    @Test
    fun aRosterUpToTheGroupCeilingDecodesAndOnePastItIsRefused() {
        val atCeiling = MlsNativeCommittedLeafSetCodec.parse(encodedLeafSet(MlsNativeCommittedLeafSetCodec.MAX_LEAVES))

        assertEquals(150, atCeiling?.leaves?.size, "a 150-leaf group must not be refused by its own projection")
        assertNull(MlsNativeCommittedLeafSetCodec.parse(encodedLeafSet(MlsNativeCommittedLeafSetCodec.MAX_LEAVES + 1)))
    }

    private fun encodedLeafSet(count: Int): ByteArray {
        val out = mutableListOf<Byte>()
        fun int(value: Int) = repeat(4) { out += (value ushr (24 - it * 8)).toByte() }
        fun frame(text: String) {
            val bytes = text.encodeToByteArray()
            int(bytes.size)
            out += bytes.toList()
        }
        out += 1
        repeat(8) { out += if (it == 7) 3 else 0 }
        int(count)
        repeat(count) { index ->
            frame("account-$index")
            frame("device-$index")
            int(1)
            frame("SHA256:" + "AB".repeat(32))
        }
        return out.toByteArray()
    }

    private fun active(accountId: String, deviceId: String) = MlsConversationDeviceEntry(
        accountId = accountId,
        deviceId = deviceId,
        keyVersion = 1,
        ciphersuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
        signingKeyFingerprint = "fingerprint-$deviceId",
        lifecycle = DeviceLifecycle.Active,
    )

    private fun leaf(accountId: String, deviceId: String) =
        MlsCommittedLeaf(accountId, deviceId, 1, "fingerprint-$deviceId")

    private fun native(epoch: Long, vararg leaves: MlsCommittedLeaf) =
        MlsNativeCommittedLeafSet(epoch, leaves.toList())
}
