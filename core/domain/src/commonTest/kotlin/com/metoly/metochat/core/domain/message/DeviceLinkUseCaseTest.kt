@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.domain.message.repository.DeviceLinkRepository
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.usecase.DeviceLinkUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class DeviceLinkUseCaseTest {

    @Test
    fun qrLinkTransfersTheIdentityOnlyInsideCiphertextAndPublishesTheTargetKey() = runTest {
        val phone = CryptoPlatform().also { it.ensureIdentity() }
        val desktop = CryptoPlatform().also { it.ensureIdentity() }
        val phoneIdentity = requireNotNull(phone.identityOrNull())
        val temporaryDesktopIdentity = requireNotNull(desktop.identityOrNull())
        val relay = InMemoryDeviceLinkRepository()
        val targetKeys = RecordingDeviceKeys()
        val target = DeviceLinkUseCase(desktop, relay, targetKeys)
        val source = DeviceLinkUseCase(phone, relay, RecordingDeviceKeys())

        val qr = target.createRequest()
        assertTrue(qr.payload.startsWith("metochat://device-link/"))
        assertTrue(qr.payload.length < MAX_QR_PAYLOAD_LENGTH)
        assertNotEquals(phoneIdentity.privateKey, qr.payload)

        source.authorize(qr.payload)
        val relayedCiphertext = assertNotNull(relay.envelope)
        assertTrue(relayedCiphertext.ciphertext != phone.exportKeyBundle())

        val linkedIdentity = assertNotNull(target.awaitAndLink(qr))
        assertEquals(phoneIdentity.publicKey, linkedIdentity.publicKey)
        assertEquals(phoneIdentity.privateKey, linkedIdentity.privateKey)
        assertNotEquals(temporaryDesktopIdentity.deviceId, linkedIdentity.deviceId)
        assertEquals(1, targetKeys.publishCount)
        assertEquals(null, relay.envelope, "the target consumes the server relay once")

        // History encrypted before linking to the phone identity opens on the Desktop after import.
        val friend = CryptoPlatform().also { it.ensureIdentity() }
        val oldMessage = friend.encryptSession(phoneIdentity.publicKey, "existing history".encodeToByteArray())
        assertEquals("existing history", desktop.decryptSession(oldMessage).decodeToString())
    }

    @Test
    fun invalidQrIsRejectedBeforeARequestCanBeAuthorized() = runTest {
        val source = CryptoPlatform().also { it.ensureIdentity() }
        val useCase = DeviceLinkUseCase(source, InMemoryDeviceLinkRepository(), RecordingDeviceKeys())

        assertFailsWith<IllegalArgumentException> { useCase.authorize("https://example.invalid") }
    }

    private class InMemoryDeviceLinkRepository : DeviceLinkRepository {
        private var requestId: String? = null
        private var token: String? = null
        private var targetPublicKey: String? = null
        var envelope: EncryptedMessage? = null
            private set

        override suspend fun createRequest(token: String, targetPublicKey: String): String {
            this.requestId = REQUEST_ID
            this.token = token
            this.targetPublicKey = targetPublicKey
            return REQUEST_ID
        }

        override suspend fun completeRequest(requestId: String, token: String, envelope: EncryptedMessage) {
            check(requestId == this.requestId && token == this.token)
            check(this.envelope == null)
            this.envelope = envelope
        }

        override suspend fun consumeRequest(requestId: String, token: String): EncryptedMessage? {
            check(requestId == this.requestId && token == this.token)
            check(targetPublicKey != null)
            return envelope.also { envelope = null }
        }
    }

    private class RecordingDeviceKeys : E2eeDeviceKeys {
        var publishCount: Int = 0
            private set

        override suspend fun publishDeviceKey() {
            publishCount++
        }

        override suspend fun pinnedPeerKey(conversationId: ConversationId): String? = null
        override suspend fun isEndToEnd(conversationId: ConversationId): Boolean = false
        override suspend fun pendingPeerKey(conversationId: ConversationId): String? = null
        override suspend fun refreshPeerKey(conversationId: ConversationId): String? = null
        override suspend fun acceptPeerKeyChange(conversationId: ConversationId, expectedPeerKey: String): String? = null
    }

    private companion object {
        const val REQUEST_ID = "4a7d7c21-8490-4ad8-9a8e-56e85badd1a2"
        const val MAX_QR_PAYLOAD_LENGTH = 2_048
    }
}
