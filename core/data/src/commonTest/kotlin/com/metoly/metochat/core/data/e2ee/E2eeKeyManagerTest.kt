@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceFingerprint
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.data.fake.FakeConversationDao
import com.metoly.metochat.core.data.fake.FakeDeviceKeyRemoteDataSource
import com.metoly.metochat.core.data.fake.FakeLocalDataOwner
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest

/**
 * The rules that decide whether a chat is encrypted and which key it is read with
 * (ADR 0048 §2.2, §2.3).
 *
 * These are the paths where a mistake is silent rather than loud: a pin that never happens leaves a
 * chat in the clear, an overwritten pin trusts whatever key the directory handed over, and a stale
 * pin kills a conversation with nothing on screen to say why. The key-change part is the one the
 * user has to be able to trust, so it is the one that is spelled out here.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class E2eeKeyManagerTest {

    private val crypto = CryptoPlatform()
    private val deviceKeys = FakeDeviceKeyRemoteDataSource()
    private val conversations = FakeConversationDao()
    private val metadata = FakeMetadataDao()

    private fun manager(owner: FakeLocalDataOwner = FakeLocalDataOwner(ME)) = E2eeKeyManager(
        crypto = crypto,
        deviceKeys = deviceKeys,
        conversationOf = conversations::get,
        metadata = metadata,
        owner = owner,
        // The manager's own background loops live as long as the app, not as long as a test.
        applicationScope = CoroutineScope(Dispatchers.Unconfined),
    )

    @Test
    fun aNewChatPinsThePeerKeyAndIsThenEncrypted() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        manager.designate(ConversationId(CHAT), peerId = PEER)
        assertTrue(manager.isEndToEnd(ConversationId(CHAT)))

        val state = manager.stateFor(ConversationId(CHAT))

        assertTrue(state.isE2ee)
        assertEquals(PEER_KEY, state.peerKey)
        // The designation has done its job: the pin is what carries the chat from here.
        assertNull(metadata.rows.value[E2eeKeyManager.DESIGNATED_PREFIX + CHAT])
    }

    @Test
    fun aSubstitutedFirstDirectoryKeyIsPinnedButItsSafetyNumberDoesNotMatchThePeer() = runTest {
        val manager = manager()
        val realPeer = CryptoPlatform().also { it.ensureIdentity() }
        val impostor = CryptoPlatform().also { it.ensureIdentity() }
        val maliciousKey = impostor.identityOrNull()!!.publicKey
        val realKey = realPeer.identityOrNull()!!.publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to maliciousKey)
        manager.designate(ConversationId(CHAT), peerId = PEER)

        assertEquals(maliciousKey, manager.stateFor(ConversationId(CHAT)).peerKey)
        val myKey = crypto.identityOrNull()!!.publicKey
        assertNotEquals(crypto.safetyNumberOf(maliciousKey), realPeer.safetyNumberOf(myKey))

        // The pin does not retrospectively prove that the first directory answer was authentic.
        deviceKeys.peerKeys.value = mapOf(PEER to realKey)
        assertEquals(maliciousKey, manager.stateFor(ConversationId(CHAT)).peerKey)
        assertEquals(realKey, manager.refreshPeerKey(ConversationId(CHAT)))
        assertEquals(maliciousKey, manager.pinnedPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun aChatWithHistoryKeepsItsPlaintextUnlessACiphertextProvesOtherwise() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0)
        conversations.rows.value = conversations.rows.value.mapValues { (_, row) ->
            row.copy(lastMessageId = "an-old-plaintext-message")
        }

        assertFalse(manager.activate(ConversationId(CHAT), allowWithHistory = false))
        assertNull(manager.pinnedPeerKey(ConversationId(CHAT)))
        assertFalse(manager.stateFor(ConversationId(CHAT)).isE2ee)

        // A ciphertext arriving in it is the proof that the other side already treats it as E2EE.
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = true))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun aGroupIsNeverPinned() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0, kind = "group")

        assertFalse(manager.activate(ConversationId(CHAT), allowWithHistory = true))
        assertNull(manager.pinnedPeerKey(ConversationId(CHAT)))
        assertFalse(manager.isEndToEnd(ConversationId(CHAT)))
    }

    @Test
    fun aChatWithoutAKeyYetIsStillEncryptedAndFailsVisibly() = runTest {
        val manager = manager()
        manager.designate(ConversationId(CHAT), peerId = PEER)

        // The peer has not published a key: there is nothing to pin, but the chat was created as
        // E2EE, so it must not quietly send in the clear either.
        val state = manager.stateFor(ConversationId(CHAT))

        assertTrue(state.isE2ee)
        assertNull(state.peerKey)
    }

    @Test
    fun anotherAccountGetsAnIdentityOfItsOwn() = runTest {
        val manager = manager()
        manager.prepare(ME)
        val mine = requireNotNull(crypto.identityOrNull())
        assertEquals(mine.publicKey, deviceKeys.published[mine.deviceId])

        manager.prepare(SOMEONE_ELSE)

        val theirs = requireNotNull(crypto.identityOrNull())
        assertTrue(mine.publicKey != theirs.publicKey, "the previous account's key must not be reused")
        assertEquals(theirs.publicKey, deviceKeys.published[theirs.deviceId])
    }

    @Test
    fun explicitKeyPublicationSurfacesFailureAndCanBeRetried() = runTest {
        val manager = manager()
        manager.prepare(ME)
        deviceKeys.offline = true

        assertFailsWith<IllegalStateException> { manager.publishDeviceKey() }

        deviceKeys.offline = false
        manager.publishDeviceKey()
        val identity = requireNotNull(crypto.identityOrNull())
        assertEquals(identity.publicKey, deviceKeys.published[identity.deviceId])
    }

    @Test
    fun aPeerWhoReinstalledIsKeptAsideUntilTheUserAcceptsIt() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0)
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = false))

        // The peer reinstalled: the directory now publishes a key this chat has never seen.
        deviceKeys.peerKeys.value = mapOf(PEER to NEW_PEER_KEY)
        assertEquals(NEW_PEER_KEY, manager.refreshPeerKey(ConversationId(CHAT)))

        // Once a pin exists, a changed server key stays a candidate until verification.
        assertEquals(NEW_PEER_KEY, manager.pendingPeerKey(ConversationId(CHAT)))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))

        assertNull(manager.acceptPeerKeyChange(ConversationId(CHAT), expectedPeerKey = PEER_KEY))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
        assertEquals(NEW_PEER_KEY, manager.acceptPeerKeyChange(ConversationId(CHAT), expectedPeerKey = NEW_PEER_KEY))
        assertEquals(NEW_PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
        assertNull(manager.pendingPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun replacingTheDirectoryCandidateWhileTheDialogIsOpenCannotChangeThePin() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0)
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = false))
        deviceKeys.peerKeys.value = mapOf(PEER to NEW_PEER_KEY)
        assertEquals(NEW_PEER_KEY, manager.refreshPeerKey(ConversationId(CHAT)))

        // A second directory answer races the UI while the user compares the first candidate.
        metadata.put(MetadataEntity(E2eeKeyManager.CHANGED_PREFIX + CHAT, ANOTHER_PEER_KEY))
        assertNull(manager.acceptPeerKeyChange(ConversationId(CHAT), expectedPeerKey = NEW_PEER_KEY))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
        assertEquals(ANOTHER_PEER_KEY, manager.pendingPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun aKeyThatStillMatchesLeavesNothingBehindToAccept() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0)
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = false))

        assertNull(manager.refreshPeerKey(ConversationId(CHAT)))
        assertNull(manager.pendingPeerKey(ConversationId(CHAT)))
        assertNull(manager.acceptPeerKeyChange(ConversationId(CHAT), expectedPeerKey = NEW_PEER_KEY))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun anOfflineDirectoryLeavesThePinAlone() = runTest {
        val manager = manager()
        deviceKeys.peerKeys.value = mapOf(PEER to PEER_KEY)
        conversations.store(id = CHAT, activityMicros = 0)
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = false))

        deviceKeys.offline = true

        assertNull(manager.refreshPeerKey(ConversationId(CHAT)))
        assertEquals(PEER_KEY, manager.pinnedPeerKey(ConversationId(CHAT)))
        assertNull(manager.pendingPeerKey(ConversationId(CHAT)))
    }

    @Test
    fun sendingUsesTheFirstAccountBoundPinButBlocksRejectionsAndRotationsAcrossRestarts() = runTest {
        val store = InMemoryCryptoKeyStore()
        val firstCrypto = CryptoPlatform(store)
        val peer = CryptoPlatform().also { it.ensureIdentity() }
        val peerKey = peer.identityOrNull()!!.publicKey
        val first = E2eeKeyManager(firstCrypto, deviceKeys, conversations::get, metadata,
            FakeLocalDataOwner(ME), CoroutineScope(Dispatchers.Unconfined))
        deviceKeys.peerKeys.value = mapOf(PEER to peerKey)
        first.designate(ConversationId(CHAT), PEER)
        assertEquals(peerKey, first.peerKeyForVerification(ConversationId(CHAT)))
        assertEquals(PEER, metadata.get(E2eeKeyManager.PEER_ACCOUNT_PREFIX + CHAT))
        assertTrue(first.canSendToPinnedKey(ConversationId(CHAT), peerKey), "first TOFU key can encrypt")
        assertTrue(first.matchesPinnedDirectoryKey(ConversationId(CHAT), peerKey))

        val number = firstCrypto.safetyNumberOf(peerKey)!!
        firstCrypto.setDeviceTrusted(DeviceFingerprint(UserId(SOMEONE_ELSE), "", number), trusted = true)
        assertTrue(first.canSendToPinnedKey(ConversationId(CHAT), peerKey), "another account cannot verify this peer")
        firstCrypto.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", number), trusted = true)
        assertTrue(first.canSendToPinnedKey(ConversationId(CHAT), peerKey))

        val restartedCrypto = CryptoPlatform(store).also { it.ensureIdentity() }
        val restarted = E2eeKeyManager(restartedCrypto, deviceKeys, conversations::get, metadata,
            FakeLocalDataOwner(ME), CoroutineScope(Dispatchers.Unconfined))
        assertTrue(restarted.canSendToPinnedKey(ConversationId(CHAT), peerKey))
        assertFalse(restarted.canSendToPinnedKey(ConversationId(CHAT), "another key"))

        val replacement = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to replacement)
        assertEquals(replacement, restarted.refreshPeerKey(ConversationId(CHAT)))
        assertFalse(restarted.canSendToPinnedKey(ConversationId(CHAT), peerKey))
        assertFalse(restarted.canSendToPinnedKey(ConversationId(CHAT), replacement))

        // Even if the directory returns to the old key, an explicit number mismatch remains
        // blocked after reopening the app; a successful independent comparison clears it.
        deviceKeys.peerKeys.value = mapOf(PEER to peerKey)
        assertNull(restarted.refreshPeerKey(ConversationId(CHAT)))
        restartedCrypto.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", number), trusted = false)
        val reopenedCrypto = CryptoPlatform(store).also { it.ensureIdentity() }
        val reopened = E2eeKeyManager(reopenedCrypto, deviceKeys, conversations::get, metadata,
            FakeLocalDataOwner(ME), CoroutineScope(Dispatchers.Unconfined))
        assertFalse(reopened.canSendToPinnedKey(ConversationId(CHAT), peerKey))
        reopenedCrypto.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", number), trusted = true)
        assertTrue(reopened.matchesPinnedDirectoryKey(ConversationId(CHAT), peerKey))
    }

    @Test
    fun aDifferentServerPeerCannotReplaceTheSelectedPeerBeforeFirstPin() = runTest {
        val manager = manager()
        manager.designate(ConversationId(CHAT), PEER)
        conversations.store(id = CHAT, activityMicros = 0)
        conversations.rows.value = conversations.rows.value.mapValues { (_, row) -> row.copy(peerId = SOMEONE_ELSE) }
        val otherKey = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(SOMEONE_ELSE to otherKey)
        crypto.ensureIdentity()
        crypto.setDeviceTrusted(DeviceFingerprint(UserId(SOMEONE_ELSE), "", crypto.safetyNumberOf(otherKey)!!), true)

        assertNull(manager.peerIdOf(ConversationId(CHAT)))
        assertFalse(manager.activate(ConversationId(CHAT), allowWithHistory = false))
        assertNull(manager.pinnedPeerKey(ConversationId(CHAT)))
        assertTrue(manager.isEndToEnd(ConversationId(CHAT)), "a mismatched designation must not become plaintext")
    }

    @Test
    fun aMissingPinnedAccountCannotUseTheServerRowAsFirstContactAuthorization() = runTest {
        val manager = manager()
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to peerKey)
        conversations.store(id = CHAT, activityMicros = 0)
        assertTrue(manager.activate(ConversationId(CHAT), allowWithHistory = false))
        assertEquals(UserId(PEER), manager.peerAccountOf(ConversationId(CHAT)))
        assertTrue(manager.canSendToPinnedKey(ConversationId(CHAT), peerKey))

        metadata.delete(E2eeKeyManager.PEER_ACCOUNT_PREFIX + CHAT)
        assertNull(manager.peerAccountOf(ConversationId(CHAT)))
        assertFalse(manager.canSendToPinnedKey(ConversationId(CHAT), peerKey))
        assertFalse(manager.matchesPinnedDirectoryKey(ConversationId(CHAT), peerKey))
    }

    @Test
    fun conflictingConversationAccountDoesNotInheritThePinsVerification() = runTest {
        val manager = manager()
        val peerKey = CryptoPlatform().ensureIdentity().publicKey
        deviceKeys.peerKeys.value = mapOf(PEER to peerKey)
        manager.designate(ConversationId(CHAT), PEER)
        assertEquals(peerKey, manager.peerKeyForVerification(ConversationId(CHAT)))
        crypto.setDeviceTrusted(DeviceFingerprint(UserId(PEER), "", crypto.safetyNumberOf(peerKey)!!), true)
        assertTrue(manager.canSendToPinnedKey(ConversationId(CHAT), peerKey))

        conversations.store(id = CHAT, activityMicros = 0)
        conversations.rows.value = conversations.rows.value.mapValues { (_, row) -> row.copy(peerId = SOMEONE_ELSE) }
        assertNull(manager.peerIdOf(ConversationId(CHAT)))
        assertFalse(manager.canSendToPinnedKey(ConversationId(CHAT), peerKey))
    }

    private companion object {
        const val ME = "me"
        const val SOMEONE_ELSE = "someone-else"
        const val CHAT = "chat"
        /** The peer [FakeConversationDao.store] puts on a seeded row. */
        const val PEER = "peer-chat"
        const val PEER_KEY = "a peer key"
        const val NEW_PEER_KEY = "the key of the reinstalled peer"
        const val ANOTHER_PEER_KEY = "a different directory candidate"
    }
}
