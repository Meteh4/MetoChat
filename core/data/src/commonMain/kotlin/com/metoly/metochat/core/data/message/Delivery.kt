@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.ReplyPreview
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * How far the delivery of one unconfirmed message got; stored in the outbox so that it resumes
 * where it stopped after an app restart.
 *
 * @property plan `null` until the files are prepared.
 * @property uploadedPaths files already in Storage.
 * @property committing an RPC is in flight: the server may store the message. A failed attempt
 *   clears this flag so the user can manage the draft; the durable key binding still prevents an
 *   unsafe retry under the same client id. An MLS timeout/lost response is surfaced as
 *   [com.metoly.metochat.core.model.message.MessageError.DeliveryUnknown] while its exact envelope
 *   remains below.
 * @property replyTo the message being quoted (also shown on the outgoing bubble after a restart).
 * @property mediaKeys the key of every file uploaded as ciphertext (ADR 0048 §2.6), by Storage
 *   path. Stored here — before the object is uploaded — so a retry re-seals with the same key and a
 *   restart can still finish the message; a key that is lost turns its object into garbage.
 * @property encryptedForPeerKey the recipient of a direct encrypted RPC already attempted under
 *   this client id. Re-sending the same id to a different key could silently return an old server
 *   row; keep this across restarts and refuse that retry rather than switching recipients.
 * @property encryptedSenderKeyId the identity that made that attempt, for the same reason.
 * @property sealedContent the exact ciphertext, nonce, key id, and (for a group) signature/epoch
 *   that may already have reached the server. It must be stored durably before the RPC; a restart
 *   cannot re-encrypt the same client id with a different random nonce or ratchet step.
 * @property mlsEnvelope the exact serialized MLS application message and its committed group/epoch
 *   binding. It is one group-wide ciphertext for the conversation, not a per-recipient copy: the
 *   Delivery Service may fan out these same bytes to every current leaf, while each leaf keeps its
 *   own private MLS material. It is inside the payload sealed by [OutboxPayloadProtector], never a
 *   cleartext Room column. The P03-039 atomic commit path fills this before its single
 *   state-plus-outbox write; older deliveries leave it null until the real MLS sender is wired.
 * @property sealedGroupIntent set durably before any group media upload. Once this attempt chose
 *   encryption, a restart or server-side rollout change must not reinterpret it as plaintext.
 */
@Serializable
internal data class Delivery(
    val draft: MessageDraft,
    val plan: DeliveryPlan? = null,
    val uploadedPaths: Set<String> = emptySet(),
    val committing: Boolean = false,
    val replyTo: ReplyPreview? = null,
    val mediaKeys: Map<String, FileKey> = emptyMap(),
    /**
     * The sealed manifest of every uploaded object (P06-012), by Storage path.
     *
     * Stored beside [mediaKeys] for the same reason: the manifest is what the recipient verifies **before** it reads a byte, and a
     * retry that re-seals with the same key produces the same ciphertext, hence the same manifest. A delivery written by an older
     * build has keys and no manifests; its messages then carry none and keep the pre-manifest behaviour.
     */
    val mediaManifests: Map<String, AttachmentManifest> = emptyMap(),
    val encryptedForPeerKey: String? = null,
    val encryptedSenderKeyId: String? = null,
    val sealedContent: MessageContent.Encrypted? = null,
    /** Complete MLS wire bytes, group id, epoch, and authenticated data for the future MLS send path. */
    val mlsEnvelope: MlsOutboxEnvelope? = null,
    val sealedGroupIntent: Boolean = false,
)

/**
 * The exact MLS application payload that must survive a restart unchanged.
 *
 * This is deliberately part of [Delivery], so [OutboxPayloadProtector] seals it with the draft and
 * delivery progress. It is not a server DTO and it is never reconstructed by re-encrypting a
 * plaintext draft. Byte arrays are copied at the boundary and compared by content when a retry is
 * admitted to the atomic commit path. The canonical client-message ID, Group ID, epoch, and message
 * digest are stored together; a row with any missing or conflicting binding is not a confirmation.
 */
@Serializable
internal class MlsOutboxEnvelope(
    /** The serialized name stays stable while the private backing array remains copy-owned. */
    @SerialName("groupId") private var storedGroupId: ByteArray,
    val epoch: Long,
    @SerialName("serializedMessage") private var storedSerializedMessage: ByteArray,
    @SerialName("authenticatedData") private var storedAuthenticatedData: ByteArray,
    /** Exact Base64url transport submitted to the MLS RPC; empty only for pre-transport tests/rows. */
    @SerialName("transport") val transport: String = "",
    /** The one canonical client-message ID this envelope is allowed to confirm. */
    @SerialName("clientMessageId") val clientMessageId: String = "",
    /** SHA-256 of the exact serialized MLS message, copied from and checked against the native candidate. */
    @SerialName("serializedMessageDigest") private var storedSerializedMessageDigest: ByteArray = ByteArray(0),
    /** Exact native post-state fence marker used to confirm provider flush after process death. */
    @SerialName("serializedGroupState") private var storedSerializedGroupState: ByteArray = ByteArray(0),
) {
    init {
        // Copy into the serialized backing properties themselves. This keeps the JSON field names
        // stable while ensuring a caller cannot mutate the envelope after admission by retaining
        // one of the constructor arrays.
        storedGroupId = storedGroupId.copyOf()
        storedSerializedMessage = storedSerializedMessage.copyOf()
        storedAuthenticatedData = storedAuthenticatedData.copyOf()
        storedSerializedMessageDigest = storedSerializedMessageDigest.copyOf()
        storedSerializedGroupState = storedSerializedGroupState.copyOf()
        require(storedGroupId.isNotEmpty())
        require(storedSerializedMessage.isNotEmpty())
    }

    fun copyGroupId(): ByteArray = storedGroupId.copyOf()

    fun copySerializedMessage(): ByteArray = storedSerializedMessage.copyOf()

    fun copyAuthenticatedData(): ByteArray = storedAuthenticatedData.copyOf()

    fun copyTransport(): String = transport

    fun copySerializedMessageDigest(): ByteArray = storedSerializedMessageDigest.copyOf()

    fun copySerializedGroupState(): ByteArray = storedSerializedGroupState.copyOf()

    fun matches(
        expectedGroupId: ByteArray,
        expectedEpoch: Long,
        expectedMessage: ByteArray,
        expectedAuthenticatedData: ByteArray,
        expectedTransport: String? = null,
        expectedSerializedGroupState: ByteArray? = null,
        expectedClientMessageId: String? = null,
        expectedMessageDigest: ByteArray? = null,
    ): Boolean = epoch == expectedEpoch &&
        storedGroupId.contentEquals(expectedGroupId) &&
        storedSerializedMessage.contentEquals(expectedMessage) &&
        storedAuthenticatedData.contentEquals(expectedAuthenticatedData) &&
        (expectedTransport == null || transport == expectedTransport) &&
        (expectedSerializedGroupState == null || storedSerializedGroupState.contentEquals(expectedSerializedGroupState)) &&
        (expectedClientMessageId == null || clientMessageId == expectedClientMessageId) &&
        (expectedMessageDigest == null || storedSerializedMessageDigest.contentEquals(expectedMessageDigest))
}
