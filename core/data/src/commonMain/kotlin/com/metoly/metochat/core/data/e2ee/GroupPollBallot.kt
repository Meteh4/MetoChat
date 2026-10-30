@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a group ballot says once it is opened (ADR 0057).
 *
 * It names the poll and the voter *inside* the authenticated payload as well as in the row, so a
 * ballot the server moves to another poll or re-attributes to another member is refused instead of
 * being counted.
 */
@Serializable
internal data class GroupPollBallotPayload(
    val version: Int,
    val pollId: String,
    val voterId: String,
    val optionIds: List<String>,
)

/**
 * The plaintext of a group ballot, before and after [com.metoly.metochat.core.crypto.GroupMessageCipher]
 * seals it with the voter's epoch key.
 *
 * A ballot could simply be a list of option ids, but two things have to be true for a tally to mean
 * anything: the same ballot cannot be replayed onto another poll or another voter, and the
 * ciphertext length must not say how many options were picked (`[]` withdraws a vote). The payload
 * therefore carries the poll and the voter, and is padded to a fixed size exactly like the direct
 * ballot codec does.
 *
 * The group's own sender key and signing key do the rest: the ciphertext is bound to the group and
 * the epoch, and the signature proves which member's device wrote it.
 */
internal object GroupPollBallot {

    /** The client id a ballot is sealed under; the poll id is what every member can compute. */
    fun clientId(pollId: String): String = "poll:$pollId"

    /** [optionIds] as a padded payload, or `null` when the ballot cannot be represented. */
    fun encode(pollId: String, voterId: String, optionIds: List<String>): ByteArray? {
        if (!pollId.valid() || !voterId.valid() || !optionIds.valid()) return null
        return runCatching {
            val payload = GroupPollBallotPayload(
                version = VERSION,
                pollId = pollId,
                voterId = voterId,
                optionIds = optionIds,
            )
            val bytes = json.encodeToString(GroupPollBallotPayload.serializer(), payload).encodeToByteArray()
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
            // A fixed size hides how many options a ballot selects, withdrawal included.
            val padded = ByteArray(MAX_BYTES) { ' '.code.toByte() }
            bytes.copyInto(padded)
            padded
        }.getOrNull()
    }

    /**
     * The options [plaintext] names, or `null` when it is not a ballot for [pollId] by [voterId].
     *
     * A ballot of another poll, of another member, of another format version, or with options that
     * could not have been sealed are all refused; the tally then treats the row as invalid instead
     * of counting it.
     */
    fun decode(plaintext: ByteArray, pollId: String, voterId: String): List<String>? {
        if (plaintext.isEmpty() || plaintext.size > MAX_BYTES) return null
        val payload = runCatching {
            // The padding is ASCII spaces: JSON allows trailing whitespace, so this trims it.
            json.decodeFromString(GroupPollBallotPayload.serializer(), plaintext.decodeToString())
        }.getOrNull() ?: return null
        if (payload.version != VERSION || payload.pollId != pollId || payload.voterId != voterId) return null
        if (!payload.optionIds.valid()) return null
        return payload.optionIds
    }

    private fun String.valid(): Boolean = isNotBlank() && length <= MAX_IDENTIFIER_LENGTH

    private fun List<String>.valid(): Boolean =
        size <= MAX_OPTIONS && size == toSet().size && all { it.valid() }

    private const val VERSION = 1
    private const val MAX_OPTIONS = 10
    private const val MAX_IDENTIFIER_LENGTH = 128

    /** Matches the direct ballot codec, and stays well inside the group cipher's own limit. */
    private const val MAX_BYTES = 4096

    private val json = Json { ignoreUnknownKeys = false }
}
