@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What an outbox row holds once it is sealed (P01-016).
 *
 * The three columns stay together **inside** one record: the content the sender sees, how far the delivery got, and the error that stopped it. Splitting them would
 * leave the draft text and the quoted message in a neighbouring column in the clear, which is the situation the box exists to end.
 */
@Serializable
internal data class OutboxStoredPayload(
    val contentJson: String,
    val deliveryJson: String,
    val failureJson: String? = null,
)

/** What was found under an outbox row's stored content. */
internal sealed interface OutboxOpen {

    /** A sealed row that opened under this owner. */
    class Sealed(val payload: OutboxStoredPayload) : OutboxOpen

    /** A row written before the outbox was sealed: the caller decodes its own columns from the entity, as before. */
    data object Legacy : OutboxOpen

    /** Something is there and cannot be opened — a locked vault, a tampered row, another owner's payload. */
    data class Refused(val state: VaultState?) : OutboxOpen
}

/**
 * The pending outbox at rest, bound to the account it belongs to (P01-016).
 *
 * A retry reads the payload it is about to resend — the draft text, the quoted message, the exact sealed bytes, the key it was sealed for — so that payload may not
 * sit in a table in the clear for as long as the message stays pending. It is sealed before it becomes durable and opened under the owner and the client message id,
 * which is the acceptance: the same row, opened for another account, does not open, and the retry of that message does not happen.
 *
 * **A locked vault keeps the row.** Unlike a draft, an outbox entry can be money in flight: the writer logs and leaves the row where it is, so a later launch with an
 * unlocked vault resumes it. Deleting it would turn a lock screen into a lost message.
 */
internal class OutboxPayloadProtector(
    records: ProtectedRecordStore,
) {

    private val text = SealedRecordText(records, label = LABEL, schemaGeneration = SCHEMA_GENERATION)

    /** Seals one outbox payload, or answers `null` when it cannot (with the reason in [lastState]). */
    suspend fun seal(ownerId: String, clientId: String, payload: OutboxStoredPayload): String? {
        val json = Json.encodeToString(OutboxStoredPayload.serializer(), payload)
        return text.seal(ownerId, clientId, json)
    }

    /** Opens the payload stored under [stored] for this owner and client message id. */
    suspend fun open(ownerId: String, clientId: String, stored: String): OutboxOpen =
        when (val opened = text.open(ownerId, clientId, stored)) {
            is SealedTextOpen.Legacy -> OutboxOpen.Legacy
            is SealedTextOpen.Refused -> OutboxOpen.Refused(opened.state)
            is SealedTextOpen.Opened -> {
                val payload = runCatching { Json.decodeFromString(OutboxStoredPayload.serializer(), opened.plaintext) }.getOrNull()
                if (payload == null) OutboxOpen.Refused(null) else OutboxOpen.Sealed(payload)
            }
        }

    /** Why the last [seal] answered `null`, for the log line the writer prints. */
    val lastState: VaultState?
        get() = text.lastState

    private companion object {
        const val LABEL = "outbox-message"
        const val SCHEMA_GENERATION = 1
    }
}
