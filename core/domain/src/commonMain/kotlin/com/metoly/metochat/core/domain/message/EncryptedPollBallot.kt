@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.EncryptedMessage
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The poll and account a ballot is bound to inside its authenticated ciphertext. */
public data class PollBallotContext(
    val conversationId: String,
    val pollMessageId: String,
    val voterId: String,
)

/**
 * Encrypts a private ballot for a direct conversation's pinned peer key, and authenticates a
 * received ballot before it can be used in [tallyEncryptedPoll]. The caller must resolve
 * [expectedAuthorKey] from the participant's trusted identity, not from the server's ballot row.
 *
 * This codec is only the cryptographic boundary. It does not provide a transport, ensure history
 * completeness, prevent rollback of an older valid ballot, or authenticate participant membership.
 */
public class EncryptedPollBallotCodec(private val crypto: CryptoPlatform) {
    private val json: Json = Json { ignoreUnknownKeys = false }

    /** Returns null rather than sending a malformed ballot. Empty options withdraw a vote. */
    public fun seal(context: PollBallotContext, optionIds: List<String>, peerKey: String): EncryptedMessage? {
        if (!context.valid() || !optionIds.valid() || peerKey.isBlank()) return null
        return runCatching {
            val payload = Payload(
                version = FORMAT_VERSION,
                conversationId = context.conversationId,
                pollMessageId = context.pollMessageId,
                voterId = context.voterId,
                optionIds = optionIds,
            )
            val bytes = json.encodeToString(Payload.serializer(), payload).encodeToByteArray()
            if (bytes.size > MAX_PAYLOAD_BYTES) return null
            // Fixed-size plaintext hides how many choices were selected (including withdrawal)
            // from the ballot ciphertext length. JSON permits trailing ASCII whitespace.
            val padded = ByteArray(MAX_PAYLOAD_BYTES) { ' '.code.toByte() }
            bytes.copyInto(padded)
            crypto.encryptSession(peerKey, padded)
        }.getOrNull()
    }

    /**
     * Refuses cross-poll, cross-conversation and cross-voter replays, unknown authors and corrupt
     * ciphertext. Checking the fingerprint separately is essential: decryptSession normally also
     * accepts this device's own key to open self-copies, even when a peer key was requested.
     */
    public fun open(
        sealed: EncryptedMessage,
        context: PollBallotContext,
        expectedAuthorKey: String,
    ): AuthenticatedPollVote? {
        if (!context.valid() || expectedAuthorKey.isBlank() || sealed.senderKeyId.isBlank() ||
            sealed.ciphertext.length > 65536 || sealed.nonce.length > 256 || sealed.senderKeyId.length > 256
        ) return null
        return runCatching {
            if (crypto.fingerprintOf(expectedAuthorKey) != sealed.senderKeyId) return null
            val bytes = crypto.decryptSession(sealed, expectedSenderKeys = listOf(expectedAuthorKey))
            if (bytes.size > MAX_PAYLOAD_BYTES) return null
            val payload = json.decodeFromString(Payload.serializer(), bytes.decodeToString())
            if (payload.version != FORMAT_VERSION || payload.conversationId != context.conversationId ||
                payload.pollMessageId != context.pollMessageId || payload.voterId != context.voterId ||
                !payload.optionIds.valid()
            ) return null
            AuthenticatedPollVote(voterId = context.voterId, optionIds = payload.optionIds)
        }.getOrNull()
    }

    @Serializable
    private data class Payload(
        val version: Int,
        val conversationId: String,
        val pollMessageId: String,
        val voterId: String,
        val optionIds: List<String>,
    )

    private companion object {
        const val FORMAT_VERSION = 1
        const val MAX_OPTIONS = 10
        const val MAX_IDENTIFIER_LENGTH = 128
        const val MAX_PAYLOAD_BYTES = 4096

        fun PollBallotContext.valid(): Boolean =
            listOf(conversationId, pollMessageId, voterId).all { it.isNotBlank() && it.length <= MAX_IDENTIFIER_LENGTH }

        fun List<String>.valid(): Boolean = size <= MAX_OPTIONS && size == toSet().size &&
            all { it.isNotBlank() && it.length <= MAX_IDENTIFIER_LENGTH }
    }
}
