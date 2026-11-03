@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.EmptyResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.LinkPreview
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.serialization.Serializable

/** Explicit per-chat installation reconciliation, never an account membership edit or a send
 * permission. The success state means the SERVER activated an exact native MLS Commit. */
@Serializable
public enum class MlsDeviceSyncResult {
    UpToDate, Updated, AwaitingReceipts, RetryExactCommit, Conflict, Offline, Unavailable, SessionChanged,
}

/** Explicit same-roster MLS self-update. A successful activated epoch does not imply any
 * installation was independently identified or that application sends are permitted. */
@Serializable
public enum class MlsEpochUpdateResult {
    Activated, AwaitingReceipts, RetryExactCommit, Conflict, Offline, Unavailable, SessionChanged,
}

/** Readable MLS transcript errors are separate from message-send failures. */
public enum class LocalChatExportError {
    /** No authenticated native history, locked vault, unsupported route, or malformed rows. */
    Unavailable,
    /** This installation's bounded memory export would be incomplete; no plaintext is written. */
    TooLarge,
    /** The account changed or signed out while reading the protected history. */
    SessionChanged,
}

/** Messages of the signed-in user's conversations. */
public interface MessageRepository {

    /**
     * The newest messages of [conversationId], every older page loaded with [loadOlderMessages] and
     * the user's unconfirmed messages. Live-updated while collected.
     *
     * Messages are cached in memory for the session, so re-opening a chat shows them immediately.
     * A failed refresh emits [AppResult.Failure] once and keeps the cache; the next change or
     * reconnection refreshes again.
     */
    public fun observeMessages(conversationId: ConversationId): Flow<AppResult<MessageTimeline, MessageError>>

    /** Loads the page before the oldest cached message. Does nothing when there is nothing older. */
    public suspend fun loadOlderMessages(conversationId: ConversationId): EmptyResult<MessageError>

    /**
     * Shows [draft] at once as an outgoing message and delivers it in the background: files are
     * prepared (photos compressed, video details read) and uploaded with progress, then the message
     * is stored. Delivery continues when the chat is left; a failure marks the message as failed.
     * [draft] must be valid (see `MessageDraftValidator`). With [replyTo], the message quotes it.
     * Returns false only if the request could not even be queued for this signed-in owner; a
     * queued message can still fail asynchronous native verification/delivery and remains in the
     * outgoing timeline for an explicit retry. This result is NOT a delivery confirmation.
     */
    public fun sendMessage(conversationId: ConversationId, draft: MessageDraft, replyTo: ReplyPreview? = null): Boolean

    /** A notification reply MUST remain MLS even if routing changes after enqueue. A missing
     * implementation refuses rather than entering the ordinary (possibly legacy) composer. */
    public suspend fun queueMlsNotificationReply(
        conversationId: ConversationId, ownerId: UserId, text: String,
    ): EmptyResult<MessageError> = AppResult.Failure(MessageError.EncryptionFailed)

    /** Sends a failed message again (files already uploaded are not uploaded twice). */
    public fun retryMessage(conversationId: ConversationId, clientId: ClientMessageId)

    /**
     * Removes a failed message, or cancels one whose files are still being prepared or uploaded.
     * A message already handed to the server cannot be canceled any more.
     */
    public fun discardMessage(conversationId: ConversationId, clientId: ClientMessageId)

    // Actions on stored messages need the server's answer (time limits, permissions), so they
    // only work online; offline they fail with MessageError.Network (ADR 0005).

    /** Replaces the text, or the caption (`null` removes it), of one of the user's own messages. */
    public suspend fun editMessage(messageId: MessageId, text: String?): EmptyResult<MessageError>

    /** Deletes one of the user's own messages for everyone; a placeholder remains. */
    public suspend fun deleteMessageForEveryone(messageId: MessageId): EmptyResult<MessageError>

    /** Removes messages from the signed-in user's view only; the other participant keeps them. */
    public suspend fun deleteMessagesForMe(messageIds: List<MessageId>): EmptyResult<MessageError>

    /** Sets the user's reaction to a message, replacing an earlier one; `null` removes it. */
    public suspend fun setReaction(messageId: MessageId, emoji: String?): EmptyResult<MessageError>

    /** Emits the signed-in user's most recently applied reactions, newest first. */
    public fun observeRecentReactions(): Flow<List<String>> = emptyFlow()

    /** Stars or unstars a message for the signed-in user only. */
    public suspend fun setStarred(messageId: MessageId, starred: Boolean): EmptyResult<MessageError>

    /** Replaces the signed-in user's votes on a poll; an empty [optionIds] withdraws the vote. */
    public suspend fun voteOnPoll(
        conversationId: ConversationId,
        messageId: MessageId,
        optionIds: List<String>,
    ): EmptyResult<MessageError>

    /**
     * The stored copy of one message, or `null` when this device does not hold it. Reads the device
     * database only (R-OFF-1): an action is offered on a message the user is looking at, which is a
     * message this device has stored.
     */
    /**
     * The peer device keys (Base64) [conversationId] is pinned to, or an empty list for a legacy
     * plaintext conversation (ADR 0048). Decryption uses them to refuse a message sealed by a key
     * the conversation was not pinned to.
     */
    public suspend fun e2eePeerKeys(conversationId: ConversationId): List<String> = emptyList()

    /**
     * Locally known participants of a direct conversation, not the sender claimed by a message
     * row. `null` fails closed when ownership/peer identity is not available. Decryption checks the
     * authenticated header key against this role before attributing plaintext to a user.
     */
    public suspend fun directMessageParticipants(conversationId: ConversationId): DirectMessageParticipants? = null

    /**
     * Opens the group ciphertext of [message] (ADR 0057): the sender's epoch key must be pinned,
     * its independent signature must verify and its epoch must be one this device holds.
     *
     * Returns `null` when any of that fails — a group message this device cannot authenticate is
     * never shown, and a group message is never opened with the direct-chat key path. The default
     * returns `null`, so an implementation without group support refuses instead of guessing.
     */
    public suspend fun openGroupContent(message: Message): MessageContent? = null

    /**
     * Whether anything sent to [conversationId] has to travel sealed (ADR 0048, ADR 0057).
     *
     * The send path decides this for itself; the answer is needed by the actions that would
     * otherwise let the server make the row — forwarding copies a stored row server-side, which in
     * a sealed conversation would store a plaintext copy. The default answers `false`, which only
     * means "this implementation does not know": a plaintext row in an encrypted group is still
     * refused by the server (EG013), so the worst case is a visible failure, never a downgrade.
     */
    public suspend fun requiresSealedSend(conversationId: ConversationId): Boolean = false

    /** MLS's protected native history can search all local pages without asking the relay.
     * Legacy encrypted chats still search only their already-opened timeline. Fail closed on
     * an unknown route; this flag must never authorize a plaintext server query. */
    public suspend fun supportsFullLocalSearch(conversationId: ConversationId): Boolean = false

    /**
     * Explicit, local-only, readable export of THIS installation's completed MLS history.
     * The caller must first obtain informed user consent and an OS-selected destination; a
     * canceled picker must never decrypt anything. Never use a server DSAR ZIP, Room plaintext,
     * a legacy route, or an app-cache plaintext file as the source/destination. Attachments are
     * described but not copied. Bounded in memory; an oversize chat fails, never truncates.
     */
    public suspend fun exportLocalMlsTranscript(
        conversationId: ConversationId,
    ): AppResult<String, LocalChatExportError> = AppResult.Failure(LocalChatExportError.Unavailable)

    /**
     * Forwarding must distinguish the native MLS transport from older sealed/legacy chats before
     * it downloads a file or constructs a resend draft. `null` means the route cannot be trusted:
     * never guess a legacy path. The native sender still verifies its local group and trust policy.
     */
    public suspend fun isNativeMlsConversation(conversationId: ConversationId): Boolean? = null

    /** Local native signers in the current signed MLS group; null if routing/store/tree is
     * unknown. An empty list must NEVER mean every installation is verified. */
    public suspend fun mlsDeviceIdentities(conversationId: ConversationId): List<MlsDeviceIdentity>? = null

    /** The other installation's code was compared OUTSIDE this conversation and the native
     * owner-bound store persisted an exact (account, device, signer) receipt. This is not a
     * permission to send until the full roster/epoch/server policy is implemented and tested. */
    public suspend fun compareMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String, code: String,
    ): Boolean = false

    /** A mismatch or user decision withdraws an earlier local receipt, not the signed MLS pin. */
    public suspend fun revokeMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String,
    ): Boolean = false

    /** Explicit online repair of a changed installation roster in a native MLS direct/group
     * chat. Never authorize a person add/remove or override independent verification; callers
     * must tell the user whether the Commit activated, is awaiting receipts, or needs retry. */
    public suspend fun syncMlsDevices(conversationId: ConversationId): MlsDeviceSyncResult =
        MlsDeviceSyncResult.Unavailable

    /** Owner-bound, local-only hint for showing exact-Commit recovery when the current signer
     * list must be hidden. It never returns codes or grants send/identity permission. */
    public suspend fun hasPendingMlsEpoch(conversationId: ConversationId): Boolean = false

    /** Manual, online epoch self-update for the exact unchanged signed roster in a native MLS
     * direct/group chat. retryOnly refuses to prepare a new Commit if codes are unavailable. */
    public suspend fun rotateMlsEpoch(
        conversationId: ConversationId, retryOnly: Boolean = false,
    ): MlsEpochUpdateResult = MlsEpochUpdateResult.Unavailable

    /**
     * Authenticate the UI-requested MLS read ID against native history, then return the latest
     * contiguous native receive cursor for the server's delivery-order read boundary. Neither an
     * untrusted server ID nor a legacy Room row may advance an MLS read cursor.
     */
    public suspend fun mlsReadBoundary(conversationId: ConversationId, messageId: MessageId): MlsReadBoundary =
        MlsReadBoundary.Unavailable

    /**
     * True ONLY for an established legacy group E2EE session. Unlike [requiresSealedSend], a
     * pending MLS-from-birth chat or an unavailable routing answer must not show a lock claiming
     * messages are already protected. Direct-chat key state is exposed by E2eeDeviceKeys.
     */
    public suspend fun hasActiveGroupEncryption(conversationId: ConversationId): Boolean = false

    public suspend fun storedMessage(messageId: MessageId): Message?

    /**
     * Copies file-free content into another conversation of the signed-in user (ADR 0005 §8).
     * In a legacy chat, the server copies text, locations, polls (without votes) and bundled
     * stickers; a retry uses the same client ID. For MLS→MLS, only file-free content opened in
     * this owner's native history is re-encrypted as a fresh target-bound wire. File-bearing MLS
     * forwards use [forwardNativeMlsMedia] instead; cross-transport copies are refused.
     *
     * Like every action on a stored message this needs the server's answer, so it is online-only
     * (R-OFF-10) and fails with [MessageError.Network] offline. The server refuses a target the
     * caller is not in ([MessageError.ConversationNotFound]), a source that is gone, deleted for
     * everyone or a membership event ([MessageError.MessageNotFound],
     * [MessageError.ActionNotAllowed]), a direct chat where either side has blocked the other
     * ([MessageError.Blocked], shown to the sender as a generic failure — ADR 0029 §3) and a
     * message whose files it does not copy ([MessageError.ActionNotAllowed]) — a known legacy
     * file is forwarded through [sendMessage] instead.
     *
     * A legacy success enters the target's stored timeline when watched; an MLS success refreshes
     * the authenticated native history. Neither path writes MLS plaintext into Room.
     */
    public suspend fun forwardMessage(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
    ): EmptyResult<MessageError>

    /**
     * Re-send a file-bearing message from authenticated, owner-bound native MLS history. The
     * repository checks the source and the target's verification gate BEFORE invoking [copyToDraft]
     * (which downloads and opens the source object's ciphertext locally), then rechecks ownership,
     * routing and the gate before queueing a new, target-bound encrypted media send. It never
     * accepts a Room row as the source or sends an MLS media path/key through a legacy RPC.
     *
     * Success means the new message was queued, NOT delivered: preparation, fresh-key encryption
     * and upload continue in the target's outgoing bubble, which reports any later failure.
     * The default refuses rather than letting an implementation without a native store downgrade.
     */
    public suspend fun forwardNativeMlsMedia(
        sourceMessageId: MessageId,
        targetConversationId: ConversationId,
        copyToDraft: suspend (MessageContent) -> AppResult<MessageDraft, MessageError>,
    ): EmptyResult<MessageError> = AppResult.Failure(MessageError.ActionNotAllowed)

    /**
     * One page of the signed-in user's starred messages, newest first. [before] is the exact
     * (send time, message ID) of the last *fetched* row; timestamps alone can omit ties between
     * the native MLS and legacy lists. Null requests the first page.
     */
    public suspend fun loadStarredMessages(before: MessageCursor?): AppResult<List<Message>, MessageError>

    /**
     * One page of the messages of [conversationId] whose text contains [query], newest first: the
     * newest matches, or — with [after] — the page right before them.
     *
     * This asks the server, because the device only stores the pages it has shown: filtering what is
     * stored would silently miss everything older (R-PAGE-8). A blank [query] returns nothing — the
     * conversation itself is what to show then.
     */
    public suspend fun searchMessages(
        conversationId: ConversationId,
        query: String,
        after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError>

    /**
     * Resolves server-side Open Graph metadata for [url] via the SSRF-allowlisted `unfurl-link`
     * Edge Function (ADR 0045). Only a known plaintext direct chat may request a card. Any
     * encrypted chat, group (including one still in rollout), unknown chat or missing conversation
     * ID returns `Success(null)` without sending the URL to the server. Non-previewable and
     * SSRF-blocked URLs also return null. HTML is never fetched on device.
     */
    public suspend fun unfurlLink(
        url: String,
        conversationId: ConversationId? = null,
    ): AppResult<LinkPreview?, MessageError>
}
