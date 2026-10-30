@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.model.conversation

import com.metoly.metochat.core.common.serialization.InstantIso8601Serializer
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageKind
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.serialization.Serializable

/**
 * The newest message of a conversation, as shown in the chat list.
 *
 * @property text the beginning of the text, caption or location name (the server shortens long
 * texts); empty when the message has none.
 * @property attachmentCount number of files (photos of an album).
 * @property fileName name of a document.
 * @property durationMillis length of a voice message or video.
 */
@Serializable
public data class LastMessagePreview(
    val id: MessageId,
    val senderId: UserId,
    val kind: MessageKind,
    val text: String,
    @Serializable(with = InstantIso8601Serializer::class)
    val sentAt: Instant,
    val attachmentCount: Int = 0,
    val fileName: String? = null,
    val durationMillis: Long? = null,
    /**
     * `true` when this message calls the signed-in user by name (ADR 0040). The chat list does not
     * draw it; the in-app banner uses it to honour a mention the way the push does.
     */
    val mentionsMe: Boolean = false,
    /**
     * The sealed newest message (ADR 0048 §2.10): a sealed row has no [text] on the server, so the
     * ciphertext travels with the list and is opened on the device. `null` for a plaintext
     * conversation — and for a sealed one whose preview this device could not open.
     */
    val sealed: SealedPreview? = null,
)

/**
 * The sealed form of a chat-list row: everything needed to open the newest message locally.
 *
 * It never reaches the UI — [LastMessagePreview.text] is filled in from it once the message is
 * opened (ADR 0048 §2.10) — and it is not written to the database as plaintext either: the cached
 * conversation stores this, not what it says.
 */
@Serializable
public data class SealedPreview(
    val ciphertext: String,
    val nonce: String,
    val senderKeyId: String,
    /**
     * The message the payload was sealed for (ADR 0057). A group payload is bound to its client id,
     * so a group preview cannot be opened without it; `null` for a direct sealed row.
     */
    val clientId: String? = null,
    /** The group signature over the ciphertext; `null` for a direct sealed row. */
    val signature: String? = null,
    /** The membership epoch of the group key; `null` for a direct sealed row. */
    val groupEpoch: Long? = null,
)
