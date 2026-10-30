@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.crypto.GroupMessageSignature
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.domain.group.GroupSenderKeyContext
import com.metoly.metochat.core.domain.group.GroupSenderKeyEnvelopeCodec
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryDto
import com.metoly.metochat.core.network.e2ee.GroupKeyDeliveryWriteDto
import com.metoly.metochat.core.network.e2ee.GroupEncryptionStateDto
import com.metoly.metochat.core.network.e2ee.GroupKeyRemoteDataSource
import com.metoly.metochat.core.network.e2ee.GroupKeySnapshotMemberDto
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * Distribution rules for group sender keys (ADR 0057).
 *
 * The failure paths matter more than the happy path: a member quietly left out, a pin silently
 * replaced, or a key kept after a rejected publish would each turn into a message somebody in the
 * group should not be able to read, or a message the sender cannot be held to.
 */
class GroupSenderKeyDistributorTest {

    private val alice = CryptoPlatform().also { it.ensureIdentity() }
    private val bob = CryptoPlatform().also { it.ensureIdentity() }
    private val carol = CryptoPlatform().also { it.ensureIdentity() }

    private val aliceKey = assertNotNull(alice.identityOrNull()).publicKey
    private val bobKey = assertNotNull(bob.identityOrNull()).publicKey
    private val carolKey = assertNotNull(carol.identityOrNull()).publicKey

    private val remote = FakeGroupKeyRemote()
    private val senderStore = PersistentGroupKeySessionStore(InMemoryCryptoKeyStore())
    private val pinStore = PersistentGroupMemberKeyPins(InMemoryCryptoKeyStore())
    private val distributor = GroupSenderKeyDistributor(
        crypto = alice,
        remote = remote,
        store = senderStore,
        pins = pinStore,
        envelopes = GroupSenderKeyEnvelopeCodec(alice),
        selfUserId = { ALICE },
        remoteCodeOf = { (it as? Refusal)?.code },
    )

    init {
        remote.snapshot = members()
    }

    private fun members() = listOf(
        GroupKeySnapshotMemberDto(EPOCH, ALICE, aliceKey),
        GroupKeySnapshotMemberDto(EPOCH, BOB, bobKey),
        GroupKeySnapshotMemberDto(EPOCH, CAROL, carolKey),
    )

    @Test
    fun publishesOneEnvelopePerMemberAndKeepsTheSigningKeyLocal() = runTest {
        val published = distributor.publishOwnSenderKey(GROUP) as GroupSenderKeyPublication.Ready
        assertEquals(EPOCH.toLong(), published.epoch)
        assertEquals(1, remote.publishCount)
        assertEquals(3, remote.deliveries.size)
        // Every member, including the sender, receives a sealed envelope; the sender's own copy is
        // the only one carrying the signing private key, and it is sealed to the account identity.
        val selfContext = GroupSenderKeyContext(GROUP, EPOCH.toLong(), ALICE, ALICE)
        val self = assertNotNull(
            GroupSenderKeyEnvelopeCodec(alice).open(assertNotNull(remote.deliveryTo(ALICE, ALICE)), selfContext, aliceKey),
        )
        assertEquals(published.material.signingPrivateKey, self.signingPrivateKey)
        val bobContext = GroupSenderKeyContext(GROUP, EPOCH.toLong(), ALICE, BOB)
        val peer = assertNotNull(
            GroupSenderKeyEnvelopeCodec(bob).open(assertNotNull(remote.deliveryTo(ALICE, BOB)), bobContext, aliceKey),
        )
        assertNull(peer.signingPrivateKey)
        assertContentEquals(published.material.encryptionKey, peer.encryptionKey)
        // Neither another account nor a peer's own key can open the account-addressed self copy.
        assertNull(GroupSenderKeyEnvelopeCodec(carol).open(assertNotNull(remote.deliveryTo(ALICE, ALICE)), selfContext, aliceKey))
    }

    @Test
    fun anExistingEpochKeyIsReusedInsteadOfRepublished() = runTest {
        val first = distributor.publishOwnSenderKey(GROUP) as GroupSenderKeyPublication.Ready
        val second = distributor.publishOwnSenderKey(GROUP) as GroupSenderKeyPublication.Ready
        assertEquals(1, remote.publishCount)
        assertContentEquals(first.material.encryptionKey, second.material.encryptionKey)
        assertEquals(first.material.signingPrivateKey, second.material.signingPrivateKey)
    }

    @Test
    fun aMemberWithoutAKeyOrWithAChangedKeyBlocksTheWholeBatch() = runTest {
        remote.snapshot = members().map { if (it.memberId == CAROL) it.copy(publicKey = null) else it }
        assertEquals(GroupSenderKeyPublication.MemberKeyUnavailable, distributor.publishOwnSenderKey(GROUP))
        assertEquals(0, remote.publishCount)

        remote.snapshot = members()
        assertTrue(distributor.publishOwnSenderKey(GROUP) is GroupSenderKeyPublication.Ready)
        remote.snapshot = members().map { if (it.memberId == BOB) it.copy(publicKey = carolKey) else it }
        assertEquals(GroupSenderKeyPublication.MemberKeyChanged, distributor.publishOwnSenderKey(GROUP))
        assertEquals(1, remote.publishCount)
        // The failed attempt did not replace the pin silently.
        assertEquals(bobKey, pinStore.pinnedKey(GROUP, BOB))
    }

    @Test
    fun theServerCannotSubstituteThisAccountsOwnKey() = runTest {
        remote.snapshot = members().map { if (it.memberId == ALICE) it.copy(publicKey = bobKey) else it }
        assertEquals(GroupSenderKeyPublication.MemberKeyChanged, distributor.publishOwnSenderKey(GROUP))
    }

    @Test
    fun aRemovedAccountDoesNotEncryptForTheGroup() = runTest {
        remote.snapshot = members().filter { it.memberId != ALICE }
        assertEquals(GroupSenderKeyPublication.NotAMember, distributor.publishOwnSenderKey(GROUP))
        assertEquals(0, remote.publishCount)
    }

    @Test
    fun aStaleEpochIsReportedAndNothingIsStored() = runTest {
        remote.publishFailure = Refusal("EG011")
        assertEquals(GroupSenderKeyPublication.StaleEpoch(EPOCH.toLong()), distributor.publishOwnSenderKey(GROUP))
        assertNull(distributor.senderKey(GROUP, EPOCH.toLong(), ALICE))
    }

    @Test
    fun aLinkedDeviceRecoversTheEnvelopeAnotherDevicePublished() = runTest {
        val linked = CryptoPlatform().also { it.importKeyBundleAsLinkedDevice(alice.exportKeyBundle()) }
        val signing = GroupMessageSignature().generateKeyPair()
        val otherDeviceKey = GroupSenderKeyMaterial(ByteArray(32) { 3 }, signing.publicKey, signing.privateKey)
        val self = assertNotNull(
            GroupSenderKeyEnvelopeCodec(linked).seal(
                GroupSenderKeyContext(GROUP, EPOCH.toLong(), ALICE, ALICE),
                otherDeviceKey,
                aliceKey,
            ),
        )
        remote.deliveries += ALICE to GroupKeyDeliveryDto(ALICE, self.ciphertext, self.nonce, self.senderKeyId)
        remote.publishFailure = Refusal("EG012")
        val recovered = distributor.publishOwnSenderKey(GROUP) as GroupSenderKeyPublication.Ready
        assertEquals(otherDeviceKey.signingPrivateKey, recovered.material.signingPrivateKey)
        assertContentEquals(otherDeviceKey.encryptionKey, recovered.material.encryptionKey)
    }

    @Test
    fun anUnrecoverableConflictOrAMissingMemberKeyIsVisible() = runTest {
        remote.publishFailure = Refusal("EG012")
        assertEquals(GroupSenderKeyPublication.AlreadyPublished, distributor.publishOwnSenderKey(GROUP))
        remote.publishFailure = null
        remote.snapshot = members().map { if (it.memberId == CAROL) it.copy(publicKey = null) else it }
        assertEquals(GroupSenderKeyPublication.MemberKeyUnavailable, distributor.publishOwnSenderKey(GROUP))
        assertEquals(0, remote.publishCount)
    }

    @Test
    fun aPeerDeliveryOpensOnlyWhenThatSenderIsPinned() = runTest {
        assertTrue(distributor.publishOwnSenderKey(GROUP) is GroupSenderKeyPublication.Ready)
        val bobSigning = GroupMessageSignature().generateKeyPair()
        val fromBob = assertNotNull(
            GroupSenderKeyEnvelopeCodec(bob).seal(
                GroupSenderKeyContext(GROUP, EPOCH.toLong(), BOB, ALICE),
                GroupSenderKeyMaterial(ByteArray(32) { 9 }, bobSigning.publicKey),
                aliceKey,
            ),
        )
        remote.deliveries += ALICE to GroupKeyDeliveryDto(BOB, fromBob.ciphertext, fromBob.nonce, fromBob.senderKeyId)
        val opened = assertNotNull(distributor.senderKey(GROUP, EPOCH.toLong(), BOB))
        assertContentEquals(ByteArray(32) { 9 }, opened.encryptionKey)
        assertNull(opened.signingPrivateKey)
        // An unknown sender and a re-pinned key are both refused.
        assertNull(distributor.senderKey(GROUP, EPOCH.toLong(), "mallory"))
        pinStore.replace(GROUP, BOB, carolKey)
        assertNull(distributor.senderKey(GROUP, EPOCH.toLong(), BOB))
    }

    private class FakeGroupKeyRemote : GroupKeyRemoteDataSource {
        var snapshot: List<GroupKeySnapshotMemberDto> = emptyList()
        /** Recipient user id next to the delivery, as the real RPCs keep only the caller's copies. */
        val deliveries = mutableListOf<Pair<String, GroupKeyDeliveryDto>>()
        var publishCount = 0
        var publishFailure: Throwable? = null

        override suspend fun fetchSnapshot(groupId: String): List<GroupKeySnapshotMemberDto> = snapshot

        override suspend fun publishDeliveries(groupId: String, epoch: Int, deliveries: List<GroupKeyDeliveryWriteDto>) {
            publishCount++
            publishFailure?.let { throw it }
            deliveries.forEach {
                this.deliveries += it.recipientId to GroupKeyDeliveryDto(ALICE, it.ciphertext, it.nonce, it.senderKeyId)
            }
        }

        override suspend fun fetchState(groupId: String): GroupEncryptionStateDto =
            GroupEncryptionStateDto(enabled = false, epoch = snapshot.firstOrNull()?.epoch ?: 1)

        override suspend fun fetchDeliveries(groupId: String, epoch: Int): List<GroupKeyDeliveryDto> =
            deliveries.map { it.second }

        fun deliveryTo(recipient: String, sender: String): EncryptedMessage? = deliveries
            .lastOrNull { it.first == recipient && it.second.senderId == sender }
            ?.second
            ?.let { EncryptedMessage(it.ciphertext, it.nonce, it.senderKeyId) }
    }

    private class Refusal(val code: String) : Exception(code)

    private companion object {
        const val GROUP = "group"
        const val EPOCH = 4
        const val ALICE = "alice"
        const val BOB = "bob"
        const val CAROL = "carol"
    }
}
