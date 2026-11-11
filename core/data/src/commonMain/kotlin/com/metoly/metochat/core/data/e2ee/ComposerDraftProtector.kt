@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a sealed draft holds. The reply travels **inside** the sealed payload rather than in a neighbouring column, because a quoted message's text is message content
 * just as much as the draft is.
 */
@Serializable
internal data class DraftPayload(val text: String, val reply: String? = null)

/** What was found under a draft's stored text. */
internal sealed interface DraftOpen {

    /** A sealed draft that opened under this owner and conversation. */
    class Sealed(val text: String, val replyJson: String?) : DraftOpen

    /** A row written before drafts were sealed: shown as it is, and rewritten sealed the next time it is saved. */
    class Legacy(val text: String, val replyJson: String?) : DraftOpen

    /** Something is there and cannot be opened — a locked vault, a tampered row, another owner's draft. The screen shows no draft. */
    data class Refused(val state: VaultState?) : DraftOpen
}

/**
 * Drafts at rest, bound to the account and the conversation they belong to (P01-015).
 *
 * The binding is not a naming convention: [ProtectedRecordContext] carries the owner, a label, the conversation and a schema generation, and **all of them are
 * authenticated** by the record's AEAD. A draft row moved to another conversation, or a database copied to another account, fails to open — which is the acceptance
 * this class is written for, and it is proved in tests rather than argued.
 *
 * **No plaintext fallback.** If the vault refuses, [seal] answers `null` and the repository writes nothing: a draft that cannot be sealed is lost, and losing one is a
 * nuisance the file already calls acceptable — writing it in the clear is not.
 */
internal class ComposerDraftProtector(
    private val records: ProtectedRecordStore,
) {

    /** Seals a draft, or returns `null` when it cannot be sealed (with the reason in [lastState]). */
    suspend fun seal(ownerId: String, conversationId: String, text: String, replyJson: String?): String? {
        records.ensureMasterKey()?.let { state ->
            lastState = state
            return null
        }
        val payload = Json.encodeToString(DraftPayload.serializer(), DraftPayload(text = text, reply = replyJson))
        val sealed = when (val result = records.write(context(ownerId, conversationId), payload.encodeToByteArray())) {
            is ProtectedRecordSeal.Stored -> result.bytes
            is ProtectedRecordSeal.Refused -> {
                lastState = result.state
                return null
            }
            ProtectedRecordSeal.NoMasterKey -> {
                lastState = VaultState.Unavailable
                return null
            }
        }
        lastState = null
        return SEALED_PREFIX + MetadataSecretCiphertextStore.encodeBytes(sealed)
    }

    /** Opens what [stored] holds for this owner and conversation. */
    suspend fun open(ownerId: String, conversationId: String, stored: String): DraftOpen {
        if (!stored.startsWith(SEALED_PREFIX)) return DraftOpen.Legacy(text = stored, replyJson = null)
        val bytes = MetadataSecretCiphertextStore.decodeBytes(stored.removePrefix(SEALED_PREFIX))
            ?: return DraftOpen.Refused(null)
        return when (val result = records.open(context(ownerId, conversationId), bytes)) {
            is ProtectedRecordUnseal.Plaintext -> {
                val payload = runCatching { Json.decodeFromString(DraftPayload.serializer(), result.bytes.decodeToString()) }.getOrNull()
                    ?: return DraftOpen.Refused(null)
                DraftOpen.Sealed(text = payload.text, replyJson = payload.reply)
            }
            is ProtectedRecordUnseal.Refused -> DraftOpen.Refused(result.state)
            ProtectedRecordUnseal.NoMasterKey -> DraftOpen.Refused(VaultState.Unavailable)
            ProtectedRecordUnseal.NotAuthenticated, ProtectedRecordUnseal.Unreadable -> DraftOpen.Refused(VaultState.Corrupt)
        }
    }

    /** Why the last [seal] answered `null`, for the log line the repository writes. */
    var lastState: VaultState? = null
        private set

    private fun context(ownerId: String, conversationId: String) = ProtectedRecordContext(
        ownerId = ownerId,
        label = LABEL,
        recordKey = conversationId,
        schemaGeneration = SCHEMA_GENERATION,
    )

    private companion object {
        const val LABEL = "composer-draft"
        const val SCHEMA_GENERATION = 1

        /** Marks a sealed row. A draft without it was written before this class existed and is read as it is. */
        const val SEALED_PREFIX = "sealed1:"
    }
}
