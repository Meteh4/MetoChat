@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.GroupMessageSignature
import com.metoly.metochat.core.crypto.GroupMessageCipher
import com.metoly.metochat.core.crypto.GroupMessageSignatureContext
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class GroupSenderKeyEnvelopeTest {
    @Test
    fun keysAreBoundToSenderRecipientGroupAndEpoch() = runTest {
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val bob = CryptoPlatform().also { it.ensureIdentity() }
        val eve = CryptoPlatform().also { it.ensureIdentity() }
        val aliceKey = alice.identityOrNull()!!.publicKey
        val bobKey = bob.identityOrNull()!!.publicKey
        val context = GroupSenderKeyContext("group", 1, "alice", "bob")
        val key = ByteArray(32) { it.toByte() }
        val signingKey = GroupMessageSignature().generateKeyPair()
        val material = GroupSenderKeyMaterial(key, signingKey.publicKey)
        val envelope = assertNotNull(GroupSenderKeyEnvelopeCodec(alice).seal(context, material, bobKey))
        val reader = GroupSenderKeyEnvelopeCodec(bob)
        val opened = assertNotNull(reader.open(envelope, context, aliceKey))
        assertContentEquals(key, opened.encryptionKey)
        assertEquals(signingKey.publicKey, opened.signingPublicKey)
        assertNull(opened.signingPrivateKey)
        assertNull(GroupSenderKeyEnvelopeCodec(alice).seal(context,
            GroupSenderKeyMaterial(key, signingKey.publicKey, signingKey.privateKey), bobKey))
        val signatures = GroupMessageSignature()
        val messageContext = GroupMessageSignatureContext("group", 1, "alice", "message")
        val signature = assertNotNull(signatures.sign(messageContext, "ciphertext", "nonce", signingKey.privateKey))
        assertTrue(signatures.verify(messageContext, "ciphertext", "nonce", signature, opened.signingPublicKey))
        val forged = assertNotNull(signatures.sign(messageContext, "ciphertext", "nonce", signatures.generateKeyPair().privateKey))
        assertFalse(signatures.verify(messageContext, "ciphertext", "nonce", forged, opened.signingPublicKey))
        val cipher = GroupMessageCipher()
        val plaintext = "private group message".encodeToByteArray()
        val encrypted = assertNotNull(cipher.seal(messageContext, plaintext, material.encryptionKey, signingKey.privateKey))
        assertContentEquals(plaintext, cipher.open(messageContext, encrypted, opened.encryptionKey, opened.signingPublicKey))
        val impersonated = assertNotNull(cipher.seal(messageContext, plaintext, opened.encryptionKey, signatures.generateKeyPair().privateKey))
        assertNull(cipher.open(messageContext, impersonated, opened.encryptionKey, opened.signingPublicKey))
        assertNull(reader.open(envelope, context.copy(groupId = "other"), aliceKey))
        assertNull(reader.open(envelope, context.copy(epoch = 2), aliceKey))
        assertNull(reader.open(envelope, context.copy(senderId = "eve"), aliceKey))
        assertNull(reader.open(envelope, context.copy(recipientId = "eve"), aliceKey))
        assertNull(reader.open(envelope, context, eve.identityOrNull()!!.publicKey))
        assertNull(GroupSenderKeyEnvelopeCodec(eve).open(envelope, context, aliceKey))
        // The sender's pairwise self-copy is not a delivery addressed to the sender.
        assertNull(GroupSenderKeyEnvelopeCodec(alice).open(envelope, context, aliceKey))
        assertNull(reader.open(envelope.copy(nonce = "invalid"), context, aliceKey))
    }

    @Test
    fun rejectsInvalidKeysAndContext() = runTest {
        val keyStore = InMemoryCryptoKeyStore()
        val alice = CryptoPlatform(keyStore).also { it.ensureIdentity() }
        val codec = GroupSenderKeyEnvelopeCodec(alice)
        val context = GroupSenderKeyContext("group", 1, "alice", "alice")
        val ownKey = alice.identityOrNull()!!.publicKey
        val signing = GroupMessageSignature().generateKeyPair()
        val key = ByteArray(32) { 7 }
        val material = GroupSenderKeyMaterial(key, signing.publicKey, signing.privateKey)
        assertNull(codec.seal(context, GroupSenderKeyMaterial(ByteArray(31), signing.publicKey, signing.privateKey), ownKey))
        assertNull(codec.seal(context, GroupSenderKeyMaterial(key, "", signing.privateKey), ownKey))
        assertNull(codec.seal(context, GroupSenderKeyMaterial(key, signing.publicKey), ownKey))
        assertNull(codec.seal(context, GroupSenderKeyMaterial(key, signing.publicKey, GroupMessageSignature().generateKeyPair().privateKey), ownKey))
        assertNull(codec.seal(context.copy(epoch = 0), material, ownKey))
        assertNull(codec.seal(context.copy(groupId = ""), material, ownKey))
        val other = CryptoPlatform().also { it.ensureIdentity() }
        assertNull(codec.seal(context, material, other.identityOrNull()!!.publicKey))
        val self = assertNotNull(codec.seal(context, material, ownKey))
        val opened = assertNotNull(codec.open(self, context, ownKey))
        assertContentEquals(key, opened.encryptionKey)
        assertEquals(signing.publicKey, opened.signingPublicKey)
        assertEquals(signing.privateKey, opened.signingPrivateKey)
        assertNull(GroupSenderKeyEnvelopeCodec(other).open(self, context, ownKey))
        // A restart with the same device-local identity can still read its own sealed envelope.
        val restarted = CryptoPlatform(keyStore).also { it.ensureIdentity() }
        val recovered = assertNotNull(GroupSenderKeyEnvelopeCodec(restarted).open(self, context, ownKey))
        assertEquals(signing.privateKey, recovered.signingPrivateKey)
        assertContentEquals(key, recovered.encryptionKey)
    }
}
