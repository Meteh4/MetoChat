@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.group

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
        val envelope = assertNotNull(GroupSenderKeyEnvelopeCodec(alice).seal(context, key, bobKey))
        val reader = GroupSenderKeyEnvelopeCodec(bob)
        assertContentEquals(key, reader.open(envelope, context, aliceKey))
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
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val codec = GroupSenderKeyEnvelopeCodec(alice)
        val context = GroupSenderKeyContext("group", 1, "alice", "alice")
        val ownKey = alice.identityOrNull()!!.publicKey
        assertNull(codec.seal(context, ByteArray(31), ownKey))
        assertNull(codec.seal(context.copy(epoch = 0), ByteArray(32), ownKey))
        assertNull(codec.seal(context.copy(groupId = ""), ByteArray(32), ownKey))
        val key = ByteArray(32) { 7 }
        val self = assertNotNull(codec.seal(context, key, ownKey))
        assertContentEquals(key, codec.open(self, context, ownKey))
    }
}
