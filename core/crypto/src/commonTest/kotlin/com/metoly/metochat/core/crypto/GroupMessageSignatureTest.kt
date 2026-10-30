@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

public class GroupMessageSignatureTest {
    @Test
    public fun signedCiphertextIsBoundToSenderMessageAndEpoch() {
        val codec = GroupMessageSignature()
        val alice = codec.generateKeyPair()
        val mallory = codec.generateKeyPair()
        assertTrue(codec.isKeyPair(alice.privateKey, alice.publicKey))
        assertFalse(codec.isKeyPair(alice.privateKey, mallory.publicKey))
        assertFalse(codec.isKeyPair("bad!", alice.publicKey))
        val context = GroupMessageSignatureContext("group", 1, "alice", "client")
        val signature = assertNotNull(codec.sign(context, "ciphertext", "nonce", alice.privateKey))
        assertTrue(codec.verify(context, "ciphertext", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context.copy(groupId = "another"), "ciphertext", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context.copy(epoch = 2), "ciphertext", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context.copy(senderId = "mallory"), "ciphertext", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context.copy(clientId = "other"), "ciphertext", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context, "changed", "nonce", signature, alice.publicKey))
        assertFalse(codec.verify(context, "ciphertext", "changed", signature, alice.publicKey))
        assertFalse(codec.verify(context, "ciphertext", "nonce", signature, mallory.publicKey))
        assertFalse(codec.verify(context, "ciphertext", "nonce", "bad!", alice.publicKey))
        assertFalse(codec.verify(context.copy(epoch = 0), "ciphertext", "nonce", signature, alice.publicKey))
    }
}
