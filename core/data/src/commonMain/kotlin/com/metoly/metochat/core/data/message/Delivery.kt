@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.media.AttachmentManifest
import com.metoly.metochat.core.model.media.FileKey
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.ReplyPreview
import kotlinx.serialization.Serializable

/**
 * How far the delivery of one unconfirmed message got; stored in the outbox so that it resumes
 * where it stopped after an app restart.
 *
 * @property plan `null` until the files are prepared.
 * @property uploadedPaths files already in Storage.
 * @property committing an RPC is in flight: the server may store the message. A failed attempt
 *   clears this flag so the user can manage the draft; the durable key binding still prevents an
 *   unsafe retry under the same client id.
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
    val sealedGroupIntent: Boolean = false,
)
