@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

public class GroupMessageCipherTest {
    @Test
    public fun refusesTamperingRebindingAndImpersonationByAnotherMember() {
        val cipher = GroupMessageCipher()
        val signatures = GroupMessageSignature()
        val alice = signatures.generateKeyPair()
        val mallory = signatures.generateKeyPair()
        val key = cipher.newSenderKey()
        val context = GroupMessageSignatureContext("group", 7, "alice", "message")
        val plaintext = "private group message".encodeToByteArray()
        val sealed = assertNotNull(cipher.seal(context, plaintext, key, alice.privateKey))
        assertContentEquals(plaintext, cipher.open(context, sealed, key, alice.publicKey))
        assertNull(cipher.open(context.copy(epoch = 8), sealed, key, alice.publicKey))
        assertNull(cipher.open(context.copy(groupId = "other"), sealed, key, alice.publicKey))
        assertNull(cipher.open(context.copy(senderId = "mallory"), sealed, key, alice.publicKey))
        assertNull(cipher.open(context.copy(clientId = "other"), sealed, key, alice.publicKey))
        assertNull(cipher.open(context, sealed.copy(nonce = "tampered"), key, alice.publicKey))
        assertNull(cipher.open(context, sealed.copy(ciphertext = "tampered"), key, alice.publicKey))
        assertNull(cipher.open(context, sealed.copy(signature = "tampered"), key, alice.publicKey))
        assertNull(cipher.open(context, sealed, cipher.newSenderKey(), alice.publicKey))
        // Another member has the encryption key but not Alice's signing private key.
        val forged = assertNotNull(cipher.seal(context, plaintext, key, mallory.privateKey))
        assertNull(cipher.open(context, forged, key, alice.publicKey))
        val again = assertNotNull(cipher.seal(context, plaintext, key, alice.privateKey))
        assertNotEquals(sealed.nonce, again.nonce)
        assertNotEquals(sealed.ciphertext, again.ciphertext)
    }

    @Test
    public fun invalidInputsFailClosed() {
        val cipher = GroupMessageCipher()
        val key = cipher.newSenderKey()
        val signing = GroupMessageSignature().generateKeyPair()
        val context = GroupMessageSignatureContext("group", 1, "alice", "message")
        assertNull(cipher.seal(context.copy(epoch = 0), byteArrayOf(), key, signing.privateKey))
        assertNull(cipher.seal(context, byteArrayOf(), ByteArray(31), signing.privateKey))
        assertNull(cipher.seal(context, ByteArray(24577), key, signing.privateKey))
        assertNull(cipher.seal(context, byteArrayOf(), key, "invalid"))
        val empty = assertNotNull(cipher.seal(context, byteArrayOf(), key, signing.privateKey))
        assertContentEquals(byteArrayOf(), cipher.open(context, empty, key, signing.publicKey))
    }
}
