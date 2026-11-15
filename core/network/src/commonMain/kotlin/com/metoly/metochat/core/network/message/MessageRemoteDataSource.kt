@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.message

import com.metoly.metochat.core.network.message.dto.ConfirmMlsMessageRequestDto
import com.metoly.metochat.core.network.message.dto.EncryptedPollBallotDto
import com.metoly.metochat.core.network.message.dto.CreatePollRequestDto
import com.metoly.metochat.core.network.message.dto.LinkPreviewDto
import com.metoly.metochat.core.network.message.dto.MessageChangesDto
import com.metoly.metochat.core.network.message.dto.MessageCursorDto
import com.metoly.metochat.core.network.message.dto.MessageDto
import com.metoly.metochat.core.network.message.dto.MlsMessageConfirmationDto
import com.metoly.metochat.core.network.message.dto.SendEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendGroupEncryptedMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMessageRequestDto
import com.metoly.metochat.core.network.message.dto.SendMlsMessageRequestDto
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** Message RPCs and change signals. Methods throw Supabase/Ktor exceptions; `core:data` maps them. */
public interface MessageRemoteDataSource {

    /** Up to [limit] messages older than [before] (or the newest ones), newest first. */
    public suspend fun fetchMessages(conversationId: String, before: MessageCursorDto?, limit: Int): List<MessageDto>

    /**
     * Up to [limit] messages of [conversationId] whose text contains [query], newest first: the
     * newest matches, or — with [before] — the page right before them. The server matches
     * (case-insensitively, anywhere in the text), the device only holds the pages it has shown.
     */
    public suspend fun searchMessages(
        conversationId: String,
        query: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto>

    /**
     * Stores the message (idempotent per [clientId]) and returns the stored row. Files referenced
     * by [request] must have been uploaded with [com.metoly.metochat.core.network.media.MediaRemoteDataSource].
     */
    public suspend fun sendMessage(conversationId: String, clientId: String, request: SendMessageRequestDto): MessageDto

    /**
     * Stores an E2EE message (idempotent per [clientId]) and returns the stored row. Ciphertext
     * material is produced client-side by CryptoPlatform; the server never sees plaintext.
     */
    public suspend fun sendEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendEncryptedMessageRequestDto,
    ): MessageDto

    /**
     * Stores a signed group ciphertext for the current membership epoch (idempotent per
     * [clientId]) and returns the stored row. The server refuses a stale epoch and, once the group
     * is switched on, any plaintext or unsigned row (ADR 0057).
     */
    public suspend fun sendGroupEncryptedMessage(
        conversationId: String,
        clientId: String,
        request: SendGroupEncryptedMessageRequestDto,
    ): MessageDto

    /**
     * Stores one opaque MLS application message for an enabled group. The request carries the
     * canonical GroupId, epoch, and serialized-message digest alongside the versioned transport;
     * the server checks that projection before returning the exact stored row. The caller must
     * invoke this only after the local MLS state-plus-outbox commit. Implementations that do not
     * ship the MLS transport remain explicitly unsupported.
     */
    public suspend fun sendMlsMessage(
        conversationId: String,
        clientId: String,
        request: SendMlsMessageRequestDto,
    ): MessageDto = throw UnsupportedOperationException("MLS transport is not supported")

    /**
     * Writes the exact accepted MLS attempt to the additive canonical ledger. This is separate from
     * [sendMlsMessage]: the legacy/public message RPC remains unchanged and this boundary never
     * grants the client direct access to `public.mls_messages`.
     */
    public suspend fun commitMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto = throw UnsupportedOperationException("MLS confirmation ledger is not supported")

    /**
     * Read-only exact confirmation for an MLS attempt whose send response may have been lost. A
     * `null` result means that this exact canonical tuple is not in the authenticated ledger; it
     * does not authorize a newly encrypted payload under the same client ID.
     */
    public suspend fun confirmMlsMessage(
        conversationId: String,
        clientId: String,
        request: ConfirmMlsMessageRequestDto,
    ): MlsMessageConfirmationDto? = throw UnsupportedOperationException("MLS confirmation lookup is not supported")

    /**
     * Up to [limit] E2EE messages older than [before] (or the newest ones), newest first.
     * Returns ciphertext; client decrypts locally via CryptoPlatform.
     */
    public suspend fun fetchEncryptedMessages(
        conversationId: String,
        before: MessageCursorDto?,
        limit: Int,
    ): List<MessageDto>

    /**
     * What changed in [conversationId] after [since] (edits, deletions, reactions), at most [limit]
     * messages per call.
     */
    public suspend fun fetchChanges(conversationId: String, since: Instant, limit: Int): MessageChangesDto

    /** Replaces the text or caption (`null` removes a caption) of an own message; returns the stored row. */
    public suspend fun editMessage(messageId: String, body: String?): MessageDto

    /**
     * Replaces the ciphertext of an own *sealed* message — an edit made on the device and sealed
     * again (ADR 0048 §2.3), since the row has no body the server could write into.
     */
    public suspend fun editEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
    ): MessageDto

    /**
     * Replaces the ciphertext of an own *group* sealed message — re-sealed for the group's current
     * epoch and signed again (ADR 0057). The server refuses it outside an enabled group.
     */
    public suspend fun editGroupEncryptedMessage(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String,
        epoch: Int,
    ): MessageDto

    /**
     * Deletes an own message for everyone. Returns the Storage paths of its files, which the caller
     * deletes (empty when it had none or was already deleted).
     */
    public suspend fun deleteMessageForEveryone(messageId: String): List<String>

    /** Removes messages from the signed-in user's view only (at most 100 per call). */
    public suspend fun deleteMessagesForMe(messageIds: List<String>)

    /** Sets the user's reaction to a message, or removes it with `null`; returns the stored row. */
    public suspend fun setReaction(messageId: String, emoji: String?): MessageDto

    /** Stars or unstars a message for the signed-in user only. Idempotent. */
    public suspend fun setStar(messageId: String, starred: Boolean)

    /** Creates a poll message (`create_poll`); returns it as stored. */
    public suspend fun createPoll(conversationId: String, clientId: String, request: CreatePollRequestDto): MessageDto

    /** Replaces the signed-in user's votes on a poll (`vote_poll`). */
    public suspend fun votePoll(messageId: String, optionIds: List<String>)

    /** Opaque ballots for the requested encrypted polls. */
    public suspend fun fetchEncryptedPollBallots(conversationId: String, messageIds: List<String>): List<EncryptedPollBallotDto> =
        throw UnsupportedOperationException("Encrypted polls are not supported")

    /** Replaces this participant's encrypted ballot, including an encrypted withdrawal. */
    public suspend fun setEncryptedPollBallot(
        messageId: String,
        ciphertext: String,
        nonce: String,
        senderKeyId: String,
        signature: String? = null,
        epoch: Int? = null,
    ): Unit = throw UnsupportedOperationException("Encrypted polls are not supported")

    /**
     * Forwards a stored message into another conversation with a fresh `client_id`.
     * Reuses the source's Storage paths (no re-upload) and returns the new row (ADR 0005 §8).
     */
    public suspend fun forwardMessage(sourceMessageId: String, targetConversationId: String, clientId: String): MessageDto

    /**
     * The signed-in user's starred messages, newest first. [beforeCreatedAt] is the `createdAt`
     * of the last row of the previous page, or `null` for the first page.
     */
    public suspend fun fetchStarredMessages(beforeCreatedAt: String?, limit: Int): List<MessageDto>

    /**
     * Unfurls [url] through the server-side `unfurl-link` Edge Function (ADR 0045). Clients never
     * fetch third-party HTML directly.
     */
    public suspend fun unfurlLink(url: String, conversationId: String? = null): LinkPreviewDto?

    /**
     * Nudges `unfurl-link` to resolve and persist `messages.link_preview` for [messageId] when an
     * environment lacks Vault `pg_net` secrets or when the background webhook has not completed yet.
     */
    public suspend fun unfurlMessageLink(messageId: String): LinkPreviewDto?

    /**
     * Emits when a message is added to [conversationId], and after every (re)join of the
     * underlying Realtime channel. Conflated.
     */
    public fun messageChanges(conversationId: String): Flow<Unit>
}
