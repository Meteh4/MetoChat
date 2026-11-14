@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * P02-005: a public key cannot be published without proof that its private half is held.
 *
 * The verifier is a fake, deliberately: the leaf key arrives with OpenMLS (P02-003), and what has to be reviewable **now** is the rule — which refusals exist, what each one
 * means, and that a copied public key cannot produce an accepted proof.
 */
class DevicePossessionProofTest {

    private val payload = DeviceBindingPayload(
        accountId = "0b9c1a2d-3e4f-4a5b-8c6d-7e8f90a1b2c3",
        deviceId = "3f2b9c1e-4d5a-4f6b-8c7d-90e1f2a3b4c5",
        keyVersion = 1,
        ciphersuite = "MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519",
        signingKeyFingerprint = "SHA256:LEAF",
    )
    private val challenge = "challenge-17"

    /** A deterministic stand-in for a real signature: anyone without [key] cannot produce one. */
    private fun fakeSignature(signedBytes: ByteArray, key: String): ByteArray =
        (key + ":" + signedBytes.toList().hashCode()).encodeToByteArray()

    private fun verifier(key: String = "SHA256:LEAF"): (ByteArray, ByteArray) -> Boolean =
        { signedBytes, signature -> signature.contentEquals(fakeSignature(signedBytes, key)) }

    private fun proof(
        deviceId: String = payload.deviceId,
        fingerprint: String = payload.signingKeyFingerprint,
        answered: String = challenge,
        key: String = "SHA256:LEAF",
    ) = DevicePossessionProof(
        deviceId = deviceId,
        signingKeyFingerprint = fingerprint,
        challenge = answered,
        signature = fakeSignature(DevicePossessionProofs.proofBytes(payload.copy(signingKeyFingerprint = fingerprint), answered), key),
    )

    @Test
    fun aProofFromTheKeyHolderIsAccepted() {
        assertEquals(
            PossessionVerification.Accepted,
            DevicePossessionProofs.verify(payload, challenge, proof(), verifier()),
        )
    }

    @Test
    fun anAbsentProofIsRefusedRatherThanTreatedAsSmaller() {
        val refused = DevicePossessionProofs.verify(payload, challenge, null, verifier())

        assertEquals(PossessionVerification.Refused(PossessionRefusal.Absent), refused)
    }

    @Test
    fun aProofAnsweringAnotherChallengeIsRefused() {
        val refused = DevicePossessionProofs.verify(payload, challenge, proof(answered = "challenge-16"), verifier())

        assertEquals(PossessionVerification.Refused(PossessionRefusal.ChallengeMismatch), refused)
    }

    @Test
    fun anotherDevicesProofIsARefusalAndNotAReplay() {
        val other = payload.copy(deviceId = "9a8b7c6d-5e4f-4a3b-8c1d-2e3f4a5b6c7d")

        val refused = DevicePossessionProofs.verify(payload, challenge, proof(deviceId = other.deviceId), verifier())

        assertEquals(PossessionVerification.Refused(PossessionRefusal.ForAnotherDevice), refused)
    }

    @Test
    fun aCopiedPublicKeyCannotProduceAnAcceptedProof() {
        // The publisher claims our fingerprint but signs with a key it actually holds: the verifier is bound to the payload's key and refuses.
        val forged = proof().copy(signature = fakeSignature(DevicePossessionProofs.proofBytes(payload, challenge), "SHA256:SOMEONE-ELSES"))

        val refused = DevicePossessionProofs.verify(payload, challenge, forged, verifier())

        assertEquals(PossessionVerification.Refused(PossessionRefusal.KeyNotPossessed), refused)
    }

    @Test
    fun aSignatureOverAnotherBindingDoesNotCarry() {
        // A proof for one device/key is not a proof for another binding, because the signed bytes change with the payload.
        val other = payload.copy(keyVersion = 2)

        val refused = DevicePossessionProofs.verify(other, challenge, proof(), verifier())

        assertEquals(PossessionVerification.Refused(PossessionRefusal.KeyNotPossessed), refused)
        assertNotEquals(
            DevicePossessionProofs.proofBytes(payload, challenge).toList(),
            DevicePossessionProofs.proofBytes(other, challenge).toList(),
        )
        assertFalse(proof().signature.isEmpty())
    }
}
