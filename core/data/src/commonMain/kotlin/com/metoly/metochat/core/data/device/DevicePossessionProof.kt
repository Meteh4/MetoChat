@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * Proof that the installation publishing a public key also **holds its private half** (P02-005).
 *
 * Without this, publishing a key is a write: anyone who can name a key — a copied fingerprint, a row from another account, a value typed into a form — can register it. The
 * signature over [DevicePossessionProofs.proofBytes] is what makes publication a proof instead: it can only be produced by whoever holds the leaf signature key.
 *
 * A copied **public** key is therefore publishable by nobody. That is the whole acceptance, and the cases in `DevicePossessionProofTest` are written to fail loudly if this
 * ever becomes a format check instead of a key check.
 */
internal data class DevicePossessionProof(
    val deviceId: String,
    val signingKeyFingerprint: String,
    /** The server's one-shot challenge this proof answers; not a timestamp, and never reused. */
    val challenge: String,
    val signature: ByteArray,
) {
    // A proof is not a secret, but two proofs over the same challenge are the same claim and comparing their bytes is how a test asserts it.
    override fun equals(other: Any?): Boolean =
        other is DevicePossessionProof &&
            deviceId == other.deviceId &&
            signingKeyFingerprint == other.signingKeyFingerprint &&
            challenge == other.challenge &&
            signature.contentEquals(other.signature)

    override fun hashCode(): Int =
        listOf(deviceId, signingKeyFingerprint, challenge).hashCode() * 31 + signature.contentHashCode()
}

/** What [DevicePossessionProofs.verify] decided. */
internal sealed interface PossessionVerification {

    data object Accepted : PossessionVerification

    data class Refused(val reason: PossessionRefusal) : PossessionVerification
}

/** Why a proof was refused. Each one is a different thing to tell the person, so none of them is folded into a boolean. */
internal sealed interface PossessionRefusal {

    /** No proof was presented at all. Publication is refused, not deferred: an absent proof is not a smaller proof. */
    data object Absent : PossessionRefusal

    /** The proof answers another challenge — an old one, or one issued for another request. */
    data object ChallengeMismatch : PossessionRefusal

    /** The proof was made for another device or another key: a replay of a legitimate proof, which is not a legitimate proof here. */
    data object ForAnotherDevice : PossessionRefusal

    /** The signature does not verify under the payload's key, i.e. whoever sent it does not hold the private half. */
    data object KeyNotPossessed : PossessionRefusal
}

/**
 * The bytes a proof signs, and the rule that checks one.
 *
 * The bytes are the binding payload followed by the challenge with its own length prefix — the same ambiguity argument as [DeviceBindingFormat]: without the prefix, a
 * longer payload with a shorter challenge would produce the same bytes as a shorter payload with a longer one, and two different claims would carry one signature.
 *
 * The verifier is a **parameter**, not a dependency on a crypto implementation: the leaf signature key does not exist yet (P02-003 is where OpenMLS provides it), and the
 * rule above is exactly what has to be reviewable before that key is real. The tests replace the verifier with a fake and still exercise every refusal.
 */
internal object DevicePossessionProofs {

    fun proofBytes(payload: DeviceBindingPayload, challenge: String): ByteArray {
        val challengeBytes = challenge.encodeToByteArray()
        val header = byteArrayOf(
            (challengeBytes.size shr 24).toByte(),
            (challengeBytes.size shr 16).toByte(),
            (challengeBytes.size shr 8).toByte(),
            challengeBytes.size.toByte(),
        )
        return DeviceBindingFormat.signedBytes(payload) + header + challengeBytes
    }

    fun verify(
        payload: DeviceBindingPayload,
        challenge: String,
        proof: DevicePossessionProof?,
        verifies: (signedBytes: ByteArray, signature: ByteArray) -> Boolean,
    ): PossessionVerification {
        if (proof == null || proof.signature.isEmpty()) return PossessionVerification.Refused(PossessionRefusal.Absent)
        if (proof.deviceId != payload.deviceId || proof.signingKeyFingerprint != payload.signingKeyFingerprint) {
            return PossessionVerification.Refused(PossessionRefusal.ForAnotherDevice)
        }
        if (proof.challenge != challenge) return PossessionVerification.Refused(PossessionRefusal.ChallengeMismatch)
        val signed = proofBytes(payload, challenge)
        if (!verifies(signed, proof.signature)) {
            return PossessionVerification.Refused(PossessionRefusal.KeyNotPossessed)
        }
        return PossessionVerification.Accepted
    }
}
