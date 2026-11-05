@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Sealing and opening group messages (ADR 0057).
 *
 * These tests use the real envelope codec and cipher: a message sealed by Alice opens for Bob, and
 * nobody — not another member holding the same sender key, not a stale epoch — can change the
 * sender, epoch, client id or ciphertext without the open failing.
 */
class GroupMessageCipherSessionTest {

    private val alice = CryptoPlatform()
    private val bob = CryptoPlatform()
    private lateinit var aliceKey: String
    private lateinit var bobKey: String
    private val remote = FakeGroupKeyRemote()
    private val alicePins = PersistentGroupMemberKeyPins(InMemoryCryptoKeyStore())
    private val bobPins = PersistentGroupMemberKeyPins(InMemoryCryptoKeyStore())
    private val aliceSession = session(alice, ALICE, alicePins)
    private val bobSession = session(bob, BOB, bobPins)

    private fun session(crypto: CryptoPlatform, userId: String, pins: PersistentGroupMemberKeyPins) =
        GroupMessageCipherSession(
            distributor = GroupSenderKeyDistributor(
                crypto = crypto,
                remote = remote,
                store = PersistentGroupKeySessionStore(InMemoryCryptoKeyStore()),
                pins = pins,
                envelopes = GroupSenderKeyEnvelopeCodec(crypto),
                selfUserId = { userId },
                remoteCodeOf = { (it as? Refusal)?.code },
            ),
            selfUserId = { userId },
        )

    /** Identity storage is suspending; initialize the fixture inside each test coroutine. */
    private suspend fun setUp() {
        aliceKey = alice.ensureIdentity().publicKey
        bobKey = bob.ensureIdentity().publicKey
        remote.snapshot = listOf(
            GroupKeySnapshotMemberDto(EPOCH, ALICE, aliceKey),
            GroupKeySnapshotMemberDto(EPOCH, BOB, bobKey),
        )
    }

    private suspend fun sealAsAlice(clientId: String = CLIENT, text: String) =
        remote.asViewer(ALICE) { aliceSession.seal(GROUP, clientId, text.encodeToByteArray()) }

    private suspend fun openAsBob(
        epoch: Long,
        senderId: String,
        clientId: String,
        message: SealedMessage,
    ) = remote.asViewer(BOB) {
        bobSession.open(GROUP, epoch, senderId, clientId, message.ciphertext, message.nonce, message.signature)
    }

    @Test
    fun aSignedReplySnapshotOpensForAnotherMemberButNotWithATamperedSignature() = runTest {
        setUp()
        val reply = ReplyPreview(MessageId("quoted"), UserId(BOB), MessageKind.Text, "Private group quote")
        val context = SealedContent.Context(GROUP, CLIENT)
        val payload = SealedContent.encode(MessageContent.Text("Group answer"), context, reply)
        val sealed = remote.asViewer(ALICE) { aliceSession.seal(GROUP, CLIENT, payload) } as GroupMessageSeal.Sealed
        bobPins.pinFirstSeen(GROUP, ALICE, aliceKey)
        val wire = SealedMessage(sealed.message.ciphertext, sealed.message.nonce, sealed.message.signature)

        val bytes = assertNotNull(openAsBob(sealed.epoch, ALICE, CLIENT, wire))
        val opened = assertIs<SealedContent.Opened.Content>(SealedContent.open(bytes, context))
        assertEquals(MessageContent.Text("Group answer"), opened.content)
        assertEquals(reply, opened.replyTo)
        assertNull(openAsBob(sealed.epoch, ALICE, CLIENT, wire.copy(signature = "wrong-signature")))
    }

    @Test
    fun aMessageSealedForTheGroupOpensForAnotherMember() = runTest {
        setUp()
        val sealed = sealAsAlice(text = "hello group") as GroupMessageSeal.Sealed
        assertEquals(EPOCH.toLong(), sealed.epoch)
        // Bob met Alice when she joined, and pinned her identity key then.
        bobPins.pinFirstSeen(GROUP, ALICE, aliceKey)
        val opened = assertNotNull(
            openAsBob(sealed.epoch, ALICE, CLIENT, sealed.message.let { SealedMessage(it.ciphertext, it.nonce, it.signature) }),
        )
        assertContentEquals("hello group".encodeToByteArray(), opened)
    }

    @Test
    fun theSenderCanReopenItsOwnMessage() = runTest {
        setUp()
        val sealed = sealAsAlice(text = "mine") as GroupMessageSeal.Sealed
        val opened = assertNotNull(
            remote.asViewer(ALICE) {
                aliceSession.open(GROUP, sealed.epoch, ALICE, CLIENT, sealed.message.ciphertext, sealed.message.nonce, sealed.message.signature)
            },
        )
        assertContentEquals("mine".encodeToByteArray(), opened)
    }

    @Test
    fun epochClientIdSenderAndCiphertextAreAllBound() = runTest {
        setUp()
        val sealed = sealAsAlice(text = "bound") as GroupMessageSeal.Sealed
        val message = SealedMessage(sealed.message.ciphertext, sealed.message.nonce, sealed.message.signature)
        bobPins.pinFirstSeen(GROUP, ALICE, aliceKey)
        assertNull(openAsBob(sealed.epoch + 1, ALICE, CLIENT, message))
        assertNull(openAsBob(sealed.epoch, ALICE, "another-client", message))
        assertNull(openAsBob(sealed.epoch, BOB, CLIENT, message))
        assertNull(openAsBob(sealed.epoch, ALICE, CLIENT, message.copy(ciphertext = message.ciphertext.dropLast(4) + "AAAA")))
        assertNull(openAsBob(sealed.epoch, ALICE, CLIENT, message.copy(signature = message.signature.dropLast(2) + "AA")))
        assertNull(openAsBob(sealed.epoch, ALICE, CLIENT, message.copy(nonce = "AAAA")))
        // The group id is part of the signature context too.
        assertNull(
            remote.asViewer(BOB) { bobSession.open("another-group", sealed.epoch, ALICE, CLIENT, message.ciphertext, message.nonce, message.signature) },
        )
    }

    @Test
    fun anUnknownEpochIsUnreadableRatherThanGuessed() = runTest {
        setUp()
        val sealed = sealAsAlice(text = "later") as GroupMessageSeal.Sealed
        bobPins.pinFirstSeen(GROUP, ALICE, aliceKey)
        remote.renameEpoch(EPOCH, EPOCH + 1)
        val message = SealedMessage(sealed.message.ciphertext, sealed.message.nonce, sealed.message.signature)
        assertNull(openAsBob((EPOCH + 1).toLong(), ALICE, CLIENT, message))
    }

    @Test
    fun aNonMemberOrEmptyMessageIsRefused() = runTest {
        setUp()
        remote.snapshot = listOf(GroupKeySnapshotMemberDto(EPOCH, BOB, bobKey))
        val refused = sealAsAlice(text = "not a member") as GroupMessageSeal.Refused
        assertEquals(GroupMessageRefusal.NOT_A_MEMBER, refused.reason)
        assertEquals(0, remote.publishCount)

        remote.snapshot = listOf(
            GroupKeySnapshotMemberDto(EPOCH, ALICE, aliceKey),
            GroupKeySnapshotMemberDto(EPOCH, BOB, bobKey),
        )
        assertEquals(
            GroupMessageRefusal.INVALID,
            (remote.asViewer(ALICE) { aliceSession.seal(GROUP, CLIENT, ByteArray(0)) } as GroupMessageSeal.Refused).reason,
        )
        assertEquals(
            GroupMessageRefusal.INVALID,
            (remote.asViewer(ALICE) { aliceSession.seal(GROUP, CLIENT, ByteArray(24577)) } as GroupMessageSeal.Refused).reason,
        )
    }

    @Test
    fun aStaleEpochRefusesWithoutSending() = runTest {
        setUp()
        remote.publishFailure = Refusal("EG011")
        val refused = sealAsAlice(text = "stale") as GroupMessageSeal.Refused
        assertEquals(GroupMessageRefusal.STALE_EPOCH, refused.reason)
        assertEquals(0, remote.publishCount)
    }

    private data class SealedMessage(val ciphertext: String, val nonce: String, val signature: String)

    private class FakeGroupKeyRemote : GroupKeyRemoteDataSource {
        var snapshot: List<GroupKeySnapshotMemberDto> = emptyList()
        val deliveries = mutableListOf<Pair<String, GroupKeyDeliveryDto>>()
        var publishCount = 0
        var publishFailure: Throwable? = null
        private var viewer: String? = null
        private var epochOffset = 0

        suspend fun <T> asViewer(userId: String, block: suspend () -> T): T {
            viewer = userId
            return block()
        }

        fun renameEpoch(from: Int, to: Int) {
            epochOffset = to - from
        }

        override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> =
            snapshot.map { it.copy(epoch = it.epoch + epochOffset) }

        override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) {
            publishFailure?.let { throw it }
            publishCount++
            deliveries.forEach {
                this.deliveries += it.recipientId to GroupKeyDeliveryDto(ALICE, it.ciphertext, it.nonce, it.senderKeyId)
            }
        }

        /** Returns the copies addressed to the account currently acting, like the real RPC. */
        override suspend fun fetchState(groupId: String): GroupEncryptionStateDto =
            GroupEncryptionStateDto(enabled = false, epoch = snapshot.firstOrNull()?.epoch ?: 1)

        override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> =
            deliveries.filter { it.first == viewer }.map { it.second }
    }

    private class Refusal(val code: String) : Exception(code)

    private companion object {
        const val GROUP = "11111111-1111-1111-1111-111111111111"
        const val EPOCH = 5
        const val ALICE = "22222222-2222-2222-2222-222222222222"
        const val BOB = "33333333-3333-3333-3333-333333333333"
        const val CLIENT = "44444444-4444-4444-4444-444444444444"
    }
}
