package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.TrustDecision
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import com.metoly.metochat.core.domain.message.usecase.ConversationSecurityUseCase
import com.metoly.metochat.core.domain.message.usecase.DeviceTrustUseCase
import com.metoly.metochat.core.domain.message.usecase.VerifySafetyNumberUseCase
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** TOFU does not authenticate the first directory result; comparison upgrades only that peer. */
class ConversationSecurityUseCaseTest {

    @Test
    fun aSubstitutedFirstKeyIsUnverifiedAndItsNumberDiffersFromTheRealPeer() = runTest {
        val mine = device()
        val peer = device()
        val impostor = device()
        val myKey = mine.identityOrNull()!!.publicKey
        val maliciousDirectoryKey = impostor.identityOrNull()!!.publicKey
        val keys = MutableDeviceKeys(pin = maliciousDirectoryKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))

        val state = assertNotNull(security.stateOf(CHAT, PEER))
        val numberOnPeersScreen = peer.safetyNumberOf(myKey)!!
        assertFalse(state.isVerified)
        assertFalse(state.isRejected)
        assertTrue(state.isPeerIdentified)
        assertNotEquals(numberOnPeersScreen, state.safetyNumber)
        assertEquals(
            TrustDecision.Untrusted,
            VerifySafetyNumberUseCase(mine).verify(security.fingerprintOf(CHAT, PEER)!!, numberOnPeersScreen),
        )
        assertTrue(security.reportMismatch(CHAT, PEER))
        assertTrue(security.stateOf(CHAT, PEER)!!.isRejected)
        assertFalse(security.stateOf(CHAT, PEER)!!.isVerified)

        // The raw primitive can seal to the server-supplied key. An unreported first-contact
        // substitution therefore exposes early messages; the send gate blocks after this report.
        val sealed = mine.encryptSession(maliciousDirectoryKey, "first message".encodeToByteArray())
        assertEquals("first message", impostor.decryptSession(sealed, listOf(myKey)).decodeToString())
    }

    @Test
    fun manualComparisonIsAnOptionalLocalAttestationForTheCurrentPeerAndKey() = runTest {
        val mine = device()
        val peer = device()
        val keys = MutableDeviceKeys(pin = peer.identityOrNull()!!.publicKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))
        val shown = assertNotNull(security.stateOf(CHAT, PEER))
        assertFalse(shown.isVerified)
        assertFalse(security.recordManualComparison(CHAT, PEER, shown.safetyNumber.take(16)))
        assertFalse(security.recordManualComparison(CHAT, null, shown.safetyNumber))
        assertFalse(security.stateOf(CHAT, PEER)!!.isVerified)

        assertTrue(security.recordManualComparison(CHAT, PEER, shown.safetyNumber))
        assertTrue(security.stateOf(CHAT, PEER)!!.isVerified)
        assertFalse(security.recordManualComparison(CHAT, PEER, shown.safetyNumber))
    }

    @Test
    fun manualComparisonCannotOverrideAChangedRejectedOrMisidentifiedKey() = runTest {
        val mine = device()
        val peer = device()
        val keys = MutableDeviceKeys(pin = peer.identityOrNull()!!.publicKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))
        val shown = assertNotNull(security.stateOf(CHAT, PEER)).safetyNumber

        keys.candidate = device().identityOrNull()!!.publicKey
        assertFalse(security.recordManualComparison(CHAT, PEER, shown))
        assertFalse(security.stateOf(CHAT, PEER)!!.isVerified)

        keys.candidate = null
        assertTrue(security.reportMismatch(CHAT, PEER))
        assertFalse(security.recordManualComparison(CHAT, PEER, shown))
        assertTrue(security.stateOf(CHAT, PEER)!!.isRejected)

        keys.account = UserId("different-peer")
        assertFalse(security.recordManualComparison(CHAT, PEER, shown))
    }

    @Test
    fun aChangedKeyNeedsTheFullMatchingNumberAndBecomesVerifiedForThisPeer() = runTest {
        val mine = device()
        val original = device()
        val replacement = device()
        val keys = MutableDeviceKeys(pin = original.identityOrNull()!!.publicKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))
        val oldFingerprint = security.fingerprintOf(CHAT, PEER)!!
        assertEquals(TrustDecision.Untrusted, security.verify(oldFingerprint, oldFingerprint.fingerprint.take(16)))
        assertFalse(security.stateOf(CHAT, PEER)!!.isVerified)
        assertEquals(
            TrustDecision.Trusted,
            security.verify(oldFingerprint, oldFingerprint.fingerprint), // Compared with the peer out of band.
        )
        assertTrue(security.stateOf(CHAT, PEER)!!.isVerified)

        keys.candidate = replacement.identityOrNull()!!.publicKey
        val changed = assertNotNull(security.stateOf(CHAT, PEER))
        val newNumber = assertNotNull(changed.changedSafetyNumber)
        assertFalse(changed.isVerified, "a pending change must not display a verified badge")
        assertFalse(security.acceptKeyChange(CHAT, PEER, newNumber, oldFingerprint.fingerprint))
        assertFalse(security.acceptKeyChange(CHAT, PEER, newNumber, newNumber.take(16)))
        assertFalse(security.acceptKeyChange(CHAT, PEER, "outdated-number", newNumber))
        assertFalse(security.acceptKeyChange(CHAT, null, newNumber, newNumber))
        assertEquals(original.identityOrNull()!!.publicKey, keys.pin)

        assertTrue(security.acceptKeyChange(CHAT, PEER, newNumber, newNumber.chunked(4).joinToString(" ")))
        assertEquals(replacement.identityOrNull()!!.publicKey, keys.pin)
        assertTrue(security.stateOf(CHAT, PEER)!!.isVerified)
        assertFalse(security.isVerified(oldFingerprint), "the old key must require comparison again if it returns")
    }

    @Test
    fun aCandidateReplacedBetweenComparisonAndPinningIsNotAccepted() = runTest {
        val mine = device()
        val original = device()
        val replacement = device()
        val unexpected = device()
        val keys = MutableDeviceKeys(pin = original.identityOrNull()!!.publicKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))
        keys.candidate = replacement.identityOrNull()!!.publicKey
        val shownNumber = assertNotNull(security.stateOf(CHAT, PEER)?.changedSafetyNumber)
        keys.beforeAccept = { keys.candidate = unexpected.identityOrNull()!!.publicKey }

        assertFalse(security.acceptKeyChange(CHAT, PEER, shownNumber, shownNumber))
        assertEquals(original.identityOrNull()!!.publicKey, keys.pin)
        assertNotEquals(shownNumber, security.stateOf(CHAT, PEER)?.changedSafetyNumber)
    }

    @Test
    fun aConflictingPeerAccountCannotDisplayOrRecordVerification() = runTest {
        val mine = device()
        val peer = device()
        val keys = MutableDeviceKeys(pin = peer.identityOrNull()!!.publicKey)
        val security = ConversationSecurityUseCase(keys, DeviceTrustUseCase(mine))
        val fingerprint = security.fingerprintOf(CHAT, PEER)!!
        assertEquals(TrustDecision.Trusted, security.verify(fingerprint, fingerprint.fingerprint))
        assertTrue(security.stateOf(CHAT, PEER)!!.isVerified)

        keys.account = UserId("not-the-pinned-peer")
        assertFalse(security.stateOf(CHAT, PEER)!!.isVerified)
        assertFalse(security.stateOf(CHAT, PEER)!!.isPeerIdentified)
        assertEquals(null, security.fingerprintOf(CHAT, PEER))
        keys.candidate = device().identityOrNull()!!.publicKey
        assertFalse(security.acceptKeyChange(CHAT, PEER,
            security.stateOf(CHAT, PEER)!!.changedSafetyNumber!!,
            security.stateOf(CHAT, PEER)!!.changedSafetyNumber!!))
        assertEquals(peer.identityOrNull()!!.publicKey, keys.pin)
    }

    private suspend fun device(): CryptoPlatform = CryptoPlatform().also { it.ensureIdentity() }

    private class MutableDeviceKeys(var pin: String?, var candidate: String? = null) : E2eeDeviceKeys {
        var beforeAccept: (() -> Unit)? = null
        var account: UserId? = PEER

        override suspend fun publishDeviceKey() = Unit
        override suspend fun pinnedPeerKey(conversationId: ConversationId): String? = pin
        override suspend fun peerAccountOf(conversationId: ConversationId): UserId? = account
        override suspend fun isEndToEnd(conversationId: ConversationId): Boolean = pin != null
        override suspend fun pendingPeerKey(conversationId: ConversationId): String? = candidate
        override suspend fun refreshPeerKey(conversationId: ConversationId): String? = candidate
        override suspend fun acceptPeerKeyChange(conversationId: ConversationId, expectedPeerKey: String): String? {
            beforeAccept?.invoke()
            if (candidate != expectedPeerKey) return null
            pin = candidate
            candidate = null
            return pin
        }
    }

    private companion object {
        val CHAT = ConversationId("chat")
        val PEER = UserId("peer")
    }
}
