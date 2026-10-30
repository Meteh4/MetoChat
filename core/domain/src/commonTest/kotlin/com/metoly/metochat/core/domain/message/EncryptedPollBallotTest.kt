@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class EncryptedPollBallotTest {
    @Test
    fun ballotCanBeOpenedByPeerAndSender() = runTest {
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val bob = CryptoPlatform().also { it.ensureIdentity() }
        val context = PollBallotContext("conversation", "poll", "alice")
        val sealed = assertNotNull(EncryptedPollBallotCodec(alice).seal(context, listOf("a", "b"), bob.identityOrNull()!!.publicKey))
        val expected = AuthenticatedPollVote("alice", listOf("a", "b"))
        assertEquals(expected, EncryptedPollBallotCodec(bob).open(sealed, context, alice.identityOrNull()!!.publicKey))
        assertEquals(expected, EncryptedPollBallotCodec(alice).open(sealed, context, alice.identityOrNull()!!.publicKey))
    }

    @Test
    fun ballotLengthDoesNotRevealNumberOfSelections() = runTest {
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val bob = CryptoPlatform().also { it.ensureIdentity() }
        val writer = EncryptedPollBallotCodec(alice)
        val context = PollBallotContext("conversation", "poll", "alice")
        val key = bob.identityOrNull()!!.publicKey
        val withdrawal = assertNotNull(writer.seal(context, emptyList(), key))
        val one = assertNotNull(writer.seal(context, listOf("a"), key))
        val several = assertNotNull(writer.seal(context, listOf("a", "b"), key))
        assertEquals(withdrawal.ciphertext.length, one.ciphertext.length)
        assertEquals(one.ciphertext.length, several.ciphertext.length)
        assertEquals(AuthenticatedPollVote("alice", listOf("a", "b")),
            EncryptedPollBallotCodec(bob).open(several, context, alice.identityOrNull()!!.publicKey))
    }

    @Test
    fun rejectsRebindingAndUntrustedAuthor() = runTest {
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val bob = CryptoPlatform().also { it.ensureIdentity() }
        val mallory = CryptoPlatform().also { it.ensureIdentity() }
        val context = PollBallotContext("conversation", "poll", "alice")
        val authorKey = alice.identityOrNull()!!.publicKey
        val sealed = assertNotNull(EncryptedPollBallotCodec(alice).seal(context, listOf("a"), bob.identityOrNull()!!.publicKey))
        val reader = EncryptedPollBallotCodec(bob)
        assertNull(reader.open(sealed, context.copy(conversationId = "other"), authorKey))
        assertNull(reader.open(sealed, context.copy(pollMessageId = "other"), authorKey))
        assertNull(reader.open(sealed, context.copy(voterId = "bob"), authorKey))
        assertNull(reader.open(sealed, context, mallory.identityOrNull()!!.publicKey))
        assertNull(reader.open(sealed.copy(senderKeyId = ""), context, authorKey))
        // The sender's self-copy must not be accepted as the peer's ballot.
        assertNull(EncryptedPollBallotCodec(alice).open(sealed, context, bob.identityOrNull()!!.publicKey))
    }

    @Test
    fun rejectsInvalidOrTamperedBallots() = runTest {
        val alice = CryptoPlatform().also { it.ensureIdentity() }
        val bob = CryptoPlatform().also { it.ensureIdentity() }
        val writer = EncryptedPollBallotCodec(alice)
        val context = PollBallotContext("conversation", "poll", "alice")
        val peerKey = bob.identityOrNull()!!.publicKey
        assertNull(writer.seal(context, listOf("a", "a"), peerKey))
        assertNull(writer.seal(context, List(11) { "$it" }, peerKey))
        assertNull(writer.seal(context.copy(pollMessageId = ""), listOf("a"), peerKey))
        val sealed = assertNotNull(writer.seal(context, emptyList(), peerKey))
        assertEquals(AuthenticatedPollVote("alice", emptyList()),
            EncryptedPollBallotCodec(bob).open(sealed, context, alice.identityOrNull()!!.publicKey))
        assertNull(EncryptedPollBallotCodec(bob).open(sealed.copy(nonce = "invalid"), context, alice.identityOrNull()!!.publicKey))
    }
}
