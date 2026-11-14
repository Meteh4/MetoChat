@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-016: a pending outbox payload is sealed under the account, and a retry recovers it only under the owner that wrote it.
 */
class OutboxPayloadProtectorTest {

    private val store = RecordTestVault.store()
    private val protector = outboxProtector(store)

    private fun outboxProtector(store: RecordTestVault.MapBackedCiphertextStore): OutboxPayloadProtector =
        OutboxPayloadProtector(ProtectedRecordStore(WrappingKeyVault(VaultForTest(store), store), CryptoPlatform()))

    @Test
    fun aPendingPayloadComesBackExactly() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CLIENT_ID, payload()))

        val opened = assertIs<OutboxOpen.Sealed>(protector.open(OWNER, CLIENT_ID, sealed))
        assertEquals(payload(), opened.payload)
    }

    @Test
    fun theStoredRowIsNotThePendingMessage() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CLIENT_ID, payload()))

        assertTrue(sealed.startsWith("sealed1:"))
        assertTrue(!sealed.contains("meet me at six"), "the pending text must not survive at rest")
        assertTrue(!sealed.contains("picked/secret.jpg"), "nor the file the message was about")
    }

    @Test
    fun anotherOwnersPayloadDoesNotOpen() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CLIENT_ID, payload()))

        assertIs<OutboxOpen.Refused>(protector.open("someone-else", CLIENT_ID, sealed))
    }

    @Test
    fun theSameOwnerUnderAnotherClientIdDoesNotOpenIt() = runTest {
        val sealed = assertNotNull(protector.seal(OWNER, CLIENT_ID, payload()))

        assertIs<OutboxOpen.Refused>(protector.open(OWNER, "another-client-id", sealed))
    }

    @Test
    fun aRowWrittenBeforeSealingIsReadAsLegacy() = runTest {
        assertIs<OutboxOpen.Legacy>(protector.open(OWNER, CLIENT_ID, "{\"type\":\"text\"}"))
    }

    @Test
    fun aLockedVaultSealsNothingAndSaysWhy() = runTest {
        val locked = RecordTestVault.store()
        locked.lock()
        val protectorOverLockedVault = outboxProtector(locked)

        assertNull(protectorOverLockedVault.seal(OWNER, CLIENT_ID, payload()))
        assertEquals(VaultState.Locked, protectorOverLockedVault.lastState)
    }

    private fun payload() = OutboxStoredPayload(
        contentJson = "{\"text\":\"meet me at six\"}",
        deliveryJson = "{\"plan\":{\"files\":[\"picked/secret.jpg\"]}}",
        failureJson = null,
    )

    private companion object {
        const val OWNER = "user-1"
        const val CLIENT_ID = "client-1"
    }
}
