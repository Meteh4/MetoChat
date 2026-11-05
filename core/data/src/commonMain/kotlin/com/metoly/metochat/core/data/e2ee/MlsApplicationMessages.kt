@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.message.MessageActionPolicy
import com.metoly.metochat.core.domain.message.MessageMentions
import com.metoly.metochat.core.domain.message.MessageSearchText
import com.metoly.metochat.core.domain.message.repository.LocalChatExportError
import com.metoly.metochat.core.domain.message.repository.MlsReadBoundary
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.HistoryErasureStatus
import com.metoly.metochat.core.model.message.MessageCursor
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.ReplyPreview
import com.metoly.metochat.core.model.message.ReplyPreviewDefaults
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.message.StickerArt
import com.metoly.metochat.core.model.message.StickerIds
import com.metoly.metochat.core.model.paging.SearchPage
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsConversationStateDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitDto
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsDeviceDirectoryRowDto
import com.metoly.metochat.core.network.e2ee.MlsKeyPackageRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupRemovalRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupSelfLeaveRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupAdditionRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsGroupRoleRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto
import com.metoly.metochat.core.network.e2ee.MlsEpochEventDto
import com.metoly.metochat.core.network.e2ee.MlsPreparedEpochCommitDto
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface MlsTitleReadbackOutcome {
    @Serializable data object NotPrepared : MlsTitleReadbackOutcome
    /** Relay returned no row for an existing native attempt; the normal sender may retry
     * ONLY these already persisted bytes after fresh role and signed-tree/live-relay checks. */
    @Serializable data object RetryExisting : MlsTitleReadbackOutcome
    @Serializable data class Confirmed(val messageId: String) : MlsTitleReadbackOutcome
    @Serializable data class Failed(val reason: MessageError) : MlsTitleReadbackOutcome
}

@Serializable
internal sealed interface MlsTextSendOutcome {
    @Serializable data class Confirmed(val messageId: String) : MlsTextSendOutcome
    @Serializable data class Failed(val reason: MessageError) : MlsTextSendOutcome
}

private class MlsServerOrderRejected : Exception("MLS feed cursor moved backwards or repeated")

/** Report only a known numeric FFI status. Native exception messages, JSON, IDs and wires can
 * carry private data from a faulty bridge and must never be forwarded to device logs. */
private val NATIVE_STATUS = Regex("^(?:iOS )?MLS native status ([0-9]{1,2})$")
internal fun safeMlsNativeStatus(error: Throwable): String {
    if (error.message == "Incompatible iOS MLS native operation set" ||
        error.message == "Incompatible MLS native operation set") return "native operation set mismatch"
    val code = NATIVE_STATUS.matchEntire(error.message.orEmpty())
        ?.groupValues?.get(1)?.toIntOrNull()
    return if (code != null && code in 1..12) "native status $code" else "unclassified native failure"
}

/** A native vault/relay refusal is not evidence that the device lost its network connection. */
internal fun mlsTimelineError(failure: RemoteFailure): MessageError = when (failure) {
    RemoteFailure.Network -> MessageError.Network
    RemoteFailure.SessionExpired -> MessageError.SessionExpired
    is RemoteFailure.Domain, RemoteFailure.Unknown -> MessageError.DecryptionFailed
}

/** A rotation is not independent identity verification and never enables application sends. */
internal sealed interface MlsEpochRotationOutcome {
    data class Activated(val epoch: Long) : MlsEpochRotationOutcome
    /** A device-only reconciliation found the complete signed tree already current. */
    data object AlreadyCurrent : MlsEpochRotationOutcome
    data object AwaitingReceipts : MlsEpochRotationOutcome
    /** A target cannot provide a fresh one-time package. A native reservation MAY exist:
     * the owner must retry the same selection/Commit, never silently abandon it. */
    data object RecipientPackagesUnavailable : MlsEpochRotationOutcome
    data object RetryExactCommit : MlsEpochRotationOutcome
    data object Conflict : MlsEpochRotationOutcome
    data object Unavailable : MlsEpochRotationOutcome
    data object SessionChanged : MlsEpochRotationOutcome
}

/** Role metadata changes no MLS tree, never authorizes sending and must wait for local Commits. */
internal sealed interface MlsGroupRoleOutcome {
    data object Updated : MlsGroupRoleOutcome
    data object AwaitingCommit : MlsGroupRoleOutcome
    data object Unavailable : MlsGroupRoleOutcome
    data object SessionChanged : MlsGroupRoleOutcome
    data class Failed(val cause: Throwable) : MlsGroupRoleOutcome
}

/**
 * App-facing file-free send, offline catch-up, protected local search and timeline over a native
 * transactional MLS store. No MLS plaintext enters Room messages or the legacy JSON outbox.
 * Only native-authenticated content from protected history reaches the UI; bad ciphertext stops
 * the ordered feed without advancing its cursor or trying a legacy RPC. A platform installation
 * still requires its owner-bound native vault and a fresh signed-tree/live-relay send policy;
 * the automatically accepted first-observed identities are not independently verified.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsApplicationMessages(
    private val native: MlsNativeApplicationStore,
    private val remote: MlsApplicationRemoteDataSource,
    private val delivery: MlsApplicationDelivery,
    private val owner: LocalDataOwner,
    private val applicationScope: CoroutineScope,
    private val verifiedForSend: suspend (ownerId: String, conversationId: String) -> Boolean,
    // Product DI also binds the SECOND relay read to a fresh signed native roster. Synthetic
    // coordinator fixtures without a native snapshot retain an explicit test-only callback.
    private val verifiedAgainstState: suspend (ownerId: String, conversationId: String,
        state: MlsConversationStateDto) -> Boolean = { userId, conversationId, _ ->
        verifiedForSend(userId, conversationId)
    },
    // Null in synthetic tests only. A never-provisioned installation has no native stars;
    // a corrupt/locked existing vault must throw rather than masquerade as an empty page.
    private val hasLocalVault: (suspend (ownerId: String) -> Boolean)? = null,
    // Product DI provides BOTH transports over the same owner-bound native handle. Synthetic
    // epoch-1 tests can omit them; a Commit then stops at its exact order, never skipped.
    private val epochRemote: MlsEpochCommitRemoteDataSource? = null,
    private val installationId: (() -> String)? = null,
    private val epochNative: MlsNativeEpochStore? = null,
    private val membershipNative: MlsNativeMembershipStore? = null,
    private val directoryRemote: MlsKeyPackageRemoteDataSource? = null,
    private val groupRemovalRemote: MlsGroupRemovalRemoteDataSource? = null,
    private val groupLeaveRemote: MlsGroupSelfLeaveRemoteDataSource? = null,
    private val groupAdditionRemote: MlsGroupAdditionRemoteDataSource? = null,
    private val groupRoleRemote: MlsGroupRoleRemoteDataSource? = null,
    private val archive: MlsHistoryArchiveCoordinator? = null,
    /** The same authenticated Welcome receiver used by foreground catch-up. An open chat may
     * accept its already-published invitation without waiting for a presence signal or next tick. */
    private val initialReceiver: MlsInitialWelcomeReceiver? = null,
    /** The same native-first successor receiver used by foreground catch-up. A missing local
     * group can join an already-published Add without waiting for another 15-second tick. */
    private val epochWelcomeReceiver: MlsEpochWelcomeReceiver? = null,
    private val remoteCodeOf: (Throwable) -> String? = {
        (it.toRemoteFailure() as? RemoteFailure.Domain)?.code
    },
) {
    @Serializable
    private data class Window(
        val items: List<Message>, val hasOlderNative: Boolean,
        /** Native cursor, not the last *visible* row: suppressed titles still occupy history. */
        val oldestNative: MlsHistoryCursor?,
        /** The complete archive was authenticated before ANY of these read-only pages appeared. */
        val recoveredCount: Int = 0,
        val hasOlderRecovered: Boolean = false,
    ) {
        val hasOlder: Boolean get() = hasOlderNative || hasOlderRecovered
    }
    private val log = Logger.withTag("MlsTimeline")
    private val windows = MutableStateFlow<Map<String, Window>>(emptyMap())
    /** AEAD-opened, read-only history; owner-scoped memory only, never the native ratchet. */
    private val recoveredViews = MutableStateFlow<Map<String, List<Message>>>(emptyMap())
    /** Retain only the newest hint so a Welcome racing a list subscription cannot leave its
     * preview blank. Every listener still reopens the owner-bound native group; replayed hints
     * grant no MLS membership, read authorization or send permission. */
    private val nativeJoins = MutableSharedFlow<Pair<String, String>>(replay = 1, extraBufferCapacity = 8)

    /** Only a native Welcome receiver calls this after a durable owner-bound group join.
     * A hint can trigger a read, never grant MLS membership or make a relay row renderable. */
    fun nativeGroupJoined(userId: String, conversationId: String) {
        if (owner.userId.value == userId) nativeJoins.tryEmit(userId to conversationId)
    }

    /** Reproject local list/header previews after a durable Welcome. The server's initial ACK
     * emits no conversation-change signal; this hint is not MLS membership or a read permit.
     * A cold subscription always opens the actual native store instead of trusting a replay. */
    fun nativeJoinChanges(userId: String): Flow<String> = nativeJoins
        .filter { (ownerId, _) -> ownerId == userId && owner.userId.value == userId }
        .map { (_, conversationId) -> conversationId }

    /** ID→chat routing from authenticated native star pages, not Room or a server star RPC. */
    private val starredIndex = MutableStateFlow<Map<String, String>>(emptyMap())
    private val locksGuard = Mutex()
    private val locks = mutableMapOf<String, Mutex>()

    init {
        applicationScope.launch {
            owner.userId.collect { userId ->
                // Account switching must not retain decrypted content from the previous owner.
                windows.update { current ->
                    if (userId == null) emptyMap() else current.filterKeys { it.startsWith("$userId/") }
                }
                recoveredViews.update { current ->
                    if (userId == null) emptyMap() else current.filterKeys { it.startsWith("$userId/") }
                }
                starredIndex.update { current ->
                    if (userId == null) emptyMap() else current.filterKeys { it.startsWith("$userId/") }
                }
                locksGuard.withLock { locks.keys.retainAll { it.startsWith("$userId/") } }
            }
        }
    }

    /** Null is NOT a negative answer: a locked/lost vault cannot authorize an old RPC. */
    suspend fun localGroupStatus(conversationId: String): Boolean? {
        val userId = owner.userId.value ?: return null
        return try {
            val found = native.hasLocalGroup(userId, conversationId)
            found.takeIf { owner.userId.value == userId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** A lock icon needs the *same* signed native group, epoch and complete signer roster as the
     * live enabled relay header. It does not say that anyone was independently identified and
     * cannot authorize a send. A stale/downgraded/offline relay or pending native Commit hides it. */
    suspend fun hasActiveGroupEncryption(conversationId: String): Boolean =
        comparisonStatus(conversationId) != null

    /** Read-only diagnostic for a complete current installation roster. Every account's OTHER
     * installations count separately. The native tree is independently reopened and verified;
     * the untrusted relay answer is checked against it, never used to create a local receipt.
     * A match is still not a proof that the server cannot change after this read. */
    suspend fun comparisonStatus(conversationId: String): MlsComparisonStatus? {
        val userId = owner.userId.value ?: return null
        if (conversationId.isBlank()) return null
        val identity = native as? MlsNativeIdentityStore ?: run {
            log.w { "MLS lock unavailable: native identity provider is missing" }
            return null
        }
        val local = try {
            identity.localComparisonSnapshot(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS lock unavailable: local signed group could not be opened: ${safeMlsNativeStatus(error)}" }
            return null
        }
        if (owner.userId.value != userId) return null
        val live = try {
            remote.state(conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val cause = when (error.toRemoteFailure()) {
                RemoteFailure.Network -> "relay transport"
                RemoteFailure.SessionExpired -> "expired session"
                is RemoteFailure.Domain -> "relay refusal"
                RemoteFailure.Unknown -> "relay response"
            }
            log.w { "MLS lock unavailable: $cause" }
            return null
        }
        if (owner.userId.value != userId) return null
        if (live == null) {
            log.w { "MLS lock unavailable: relay has no active group" }
            return null
        }
        return MlsDeviceRosterComparison.compare(userId, local, live).also { status ->
            if (status == null) log.w { "MLS lock unavailable: native group, epoch or roster differs from relay" }
        }
    }

    /** No untrusted server field is displayed as message content. Keep the text-only entrypoint
     * for callers that have no reply/mentions; both paths enter the same protected outbox. */
    suspend fun sendText(conversationId: String, clientId: String, text: String): MlsTextSendOutcome =
        sendInline(conversationId, clientId, MessageContent.Text(text))

    /** The title is a bound MLS application event, never a relay row, plaintext system event,
     * Room draft or Storage upload. The group repository checks administrator status first;
     * the same signed-tree/live-relay sender guard still applies here. This does not
     * independently authenticate any first-observed device. */
    suspend fun sendGroupTitle(
        conversationId: String, title: String, expectedOwnerId: String,
        clientId: String = Uuid.random().toString(),
    ): MlsTextSendOutcome {
        val normalized = normalizedMlsGroupTitle(title)
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        return sendContent(conversationId, clientId, MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.TitleChanged, "", "", normalized),
        ), null, emptyList(), media = false, expectedOwnerId = expectedOwnerId, groupTitle = true)
    }

    /** Static group avatar bytes stay inside the MLS application ciphertext: there is NO raw
     * photo upload, Storage key/path, Room photo field or legacy group-photo RPC. Null means
     * removal. The repository confirms current admin status; the exact ACK confirms that the
     * author was still an administrator at the moment the relay serialized this send. */
    suspend fun sendGroupPhoto(
        conversationId: String, pngBase64: String?, expectedOwnerId: String,
        clientId: String = Uuid.random().toString(),
    ): MlsTextSendOutcome {
        if (!MlsGroupPhotoInline.valid(pngBase64)) {
            return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        }
        return sendContent(conversationId, clientId, MessageContent.System(
            GroupMembershipEvent(GroupMembershipEvent.Kind.PhotoChanged, "", "", newPhoto = pngBase64),
        ), null, emptyList(), media = false, expectedOwnerId = expectedOwnerId, groupPhoto = true)
    }

    /** Change one reaction by sending a fresh, bound MLS application event. The target must be
     * in this owner's completed native history, not a bare relay ID or a Room row. No emoji or
     * target ID enters the legacy reaction RPC. The usual independent send gate still applies. */
    suspend fun sendReaction(
        messageId: String, emoji: String?, expectedOwnerId: String,
        clientId: String = MlsSilentEventIds.newClientId(),
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        // Reopen the original and its current mutation events. A previously edited target has
        // different text in the UI and the immutable sender row; comparing just those two raw
        // bodies would incorrectly refuse a reaction after an edit.
        val target = authenticatedForwardSource(messageId, userId)
            ?.takeIf(MessageActionPolicy::canReact)
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        if (emoji != null && (!MessageActionPolicy.isValidReactionEmoji(emoji) ||
                MessageActionPolicy.canonicalizeReactionEmoji(emoji) != emoji)
        ) return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        return sendContent(target.conversationId.value, clientId,
            MessageContent.Reaction(MessageId(messageId), emoji), null, emptyList(), media = false,
            expectedOwnerId = userId, reaction = true)
    }

    /** Replace this account's entire ballot in an authenticated poll. A UI row alone cannot
     * authorize the send: reopen its completed native source, enforce the option set, then use
     * the ordinary verified, exact-ACK MLS application outbox. Never call the legacy vote RPC. */
    suspend fun sendPollVote(
        messageId: String, optionIds: List<String>, expectedOwnerId: String,
        clientId: String = MlsSilentEventIds.newClientId(),
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        val target = authenticatedForwardSource(messageId, userId)
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        val poll = (target.content as? MessageContent.Poll)?.poll
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        val choices = MlsPollContent.canonicalChoices(poll, optionIds)
            ?: return MlsTextSendOutcome.Failed(MessageError.InvalidPoll)
        if (owner.userId.value != userId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        return sendContent(target.conversationId.value, clientId,
            MessageContent.PollVote(target.id, choices), null, emptyList(), media = false,
            expectedOwnerId = userId, pollVote = true)
    }

    /** Edit an own completed message without re-encrypting its original media objects. The
     * replacement body/caption and target are inside a fresh bound MLS application wire. The
     * original native row, current projected view and time window must agree before preparation;
     * a server-delayed ACK is separately checked against the authoritative event timestamp. */
    suspend fun sendEdit(
        messageId: String, text: String?, expectedOwnerId: String, now: Instant,
        clientId: String = MlsSilentEventIds.newClientId(),
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        val target = authenticatedForwardSource(messageId, userId)
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        if (now < target.sentAt || !MessageActionPolicy.canEdit(target, UserId(userId), now) ||
            text == null && target.content is MessageContent.Text
        ) return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        if (text != null && (MessageValidator.normalize(text) != text ||
                MessageValidator.validate(text) != null)
        ) return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        if (owner.userId.value != userId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        return sendContent(target.conversationId.value, clientId,
            MessageContent.Edit(target.id, text), null, emptyList(), media = false,
            expectedOwnerId = userId, edit = true, editAt = now)
    }

    /** Delete an own message for everyone by sealing only its target ID. The original ciphertext
     * and Storage objects remain intact; recipients project a visible tombstone from this event. */
    suspend fun sendRetraction(
        messageId: String, expectedOwnerId: String, now: Instant,
        clientId: String = MlsSilentEventIds.newClientId(),
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        val target = authenticatedForwardSource(messageId, userId)
            ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        if (now < target.sentAt || !MessageActionPolicy.canDeleteForEveryone(target, UserId(userId), now)) {
            return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        }
        if (owner.userId.value != userId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        return sendContent(target.conversationId.value, clientId,
            MessageContent.Retraction(target.id), null, emptyList(), media = false,
            expectedOwnerId = userId, retract = true, retractAt = now)
    }

    /** Recover a title whose immutable wire reached the relay but whose ACK was lost locally.
     * No call on this path can prepare or transmit a wire. In particular, a later demotion or
     * changed current roster cannot retroactively invalidate a previously authorized send. */
    suspend fun confirmGroupTitle(intent: MlsGroupTitleIntent, expectedOwnerId: String): MlsTitleReadbackOutcome {
        val userId = owner.userId.value ?: return MlsTitleReadbackOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTitleReadbackOutcome.Failed(MessageError.SessionExpired)
        if (intent.conversationId.isBlank() || intent.clientId.isBlank() ||
            normalizedMlsGroupTitle(intent.title) != intent.title
        ) return MlsTitleReadbackOutcome.Failed(MessageError.ActionNotAllowed)
        val expected = MessageContent.System(GroupMembershipEvent(
            GroupMembershipEvent.Kind.TitleChanged, "", "", intent.title,
        ))
        val content = try {
            SealedContent.encodeMls(expected, SealedContent.Context(intent.conversationId, intent.clientId))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
        }
        return try {
            lockFor(userId, intent.conversationId).withLock {
                if (owner.userId.value != userId) return@withLock MlsTitleReadbackOutcome.Failed(MessageError.SessionExpired)
                val existing = try {
                    native.preparedForContent(userId, intent.conversationId, intent.clientId, content)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withLock MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
                } ?: return@withLock MlsTitleReadbackOutcome.NotPrepared
                if (existing.ownerId != userId || existing.prepared.conversationId != intent.conversationId ||
                    existing.prepared.clientId != intent.clientId
                ) return@withLock MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
                when (val result = delivery.confirmCommitted(intent.clientId)) {
                    is MlsDeliveryOutcome.Confirmed -> {
                            metadataAckError(userId, intent.conversationId, intent.clientId, result.messageId, expected)
                            ?.let { return@withLock MlsTitleReadbackOutcome.Failed(it) }
                        MlsTitleReadbackOutcome.Confirmed(result.messageId)
                    }
                    MlsDeliveryOutcome.SessionChanged -> MlsTitleReadbackOutcome.Failed(MessageError.SessionExpired)
                    MlsDeliveryOutcome.ReadbackMissing -> MlsTitleReadbackOutcome.RetryExisting
                    MlsDeliveryOutcome.RetryExactWire -> MlsTitleReadbackOutcome.Failed(MessageError.Network)
                    MlsDeliveryOutcome.NoPreparedWire, MlsDeliveryOutcome.NotEnabled,
                    MlsDeliveryOutcome.ProtectedStoreUnavailable, MlsDeliveryOutcome.VerificationRequired,
                    MlsDeliveryOutcome.StaleEpoch, MlsDeliveryOutcome.ConfirmationUnknown ->
                        MlsTitleReadbackOutcome.Failed(MessageError.ConfirmationUnknown)
                }
            }
        } finally {
            content.fill(0)
        }
    }

    /** Check the native trust policy *before* preparing or uploading a single media byte.
     * The final send repeats these checks after the upload; this is not an authorization token. */
    suspend fun preflightMediaUpload(conversationId: String, clientId: String): MessageError? {
        val userId = owner.userId.value ?: return MessageError.SessionExpired
        if (conversationId.isBlank() || clientId.isBlank()) return MessageError.EncryptionFailed
        return try {
            if (!native.hasLocalGroup(userId, conversationId)) return MessageError.EncryptionFailed
            if (!verifiedForSend(userId, conversationId)) return MessageError.VerificationRequired
            if (owner.userId.value != userId) return MessageError.SessionExpired
            if (native.pending(userId).any { it.ownerId != userId ||
                    it.prepared.conversationId == conversationId && it.prepared.clientId != clientId
                }) return MessageError.Network
            val live = remote.state(conversationId) ?: return MessageError.EncryptionFailed
            if (owner.userId.value != userId) return MessageError.SessionExpired
            if (!live.enabled) return MessageError.EncryptionFailed
            if (!verifiedAgainstState(userId, conversationId, live)) {
                return MessageError.VerificationRequired
            }
            if (owner.userId.value != userId) MessageError.SessionExpired else null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MessageError.EncryptionFailed
        }
    }

    /** File-free MLS content. Quotes and mentions travel only in the bound v2 MLS ciphertext.
     * A vote event requires [sendPollVote]'s authenticated target, never this generic entrypoint. */
    suspend fun sendInline(
        conversationId: String, clientId: String, plaintext: MessageContent,
        replyTo: ReplyPreview? = null, mentions: List<UserId> = emptyList(),
    ): MlsTextSendOutcome = sendContent(conversationId, clientId, plaintext, replyTo, mentions, media = false)

    /** Forward an opened native message as a new ciphertext, without its original quote or
     * mentions. The source and target send must stay bound to the same account even if sign-out
     * happens while the action is suspended. Media needs fresh keys and paths and is not copied. */
    suspend fun forwardInline(
        sourceMessageId: String, conversationId: String, clientId: String, expectedOwnerId: String,
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (userId != expectedOwnerId) return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        val content = when (val value = authenticatedForwardSource(sourceMessageId, userId)?.content) {
            is MessageContent.Text, is MessageContent.Location -> value
            is MessageContent.Sticker -> value.takeIf { it.art is StickerArt.Bundled }
            else -> null
        } ?: return MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
        return sendContent(conversationId, clientId, content, null, emptyList(), media = false, expectedOwnerId = userId)
    }

    /** A fully sealed MLS media plan. Raw local files, missing per-object keys or a legacy bucket
     * path cannot cross this boundary, even when a caller bypasses the composer. */
    suspend fun sendMedia(
        conversationId: String, clientId: String, plaintext: MessageContent,
        replyTo: ReplyPreview? = null,
    ): MlsTextSendOutcome = sendContent(conversationId, clientId, plaintext, replyTo, emptyList(), media = true)

    private suspend fun sendContent(
        conversationId: String, clientId: String, plaintext: MessageContent,
        replyTo: ReplyPreview?, mentions: List<UserId>, media: Boolean,
        expectedOwnerId: String? = null, groupTitle: Boolean = false, groupPhoto: Boolean = false,
        reaction: Boolean = false, edit: Boolean = false, editAt: Instant? = null,
        retract: Boolean = false, retractAt: Instant? = null, pollVote: Boolean = false,
    ): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (expectedOwnerId != null && userId != expectedOwnerId) {
            return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        }
        // The reserved `8e2e` ID suppresses server unread/push without exposing action type. Never
        // let a visible payload use it: recipients also check the MLS-authenticated inner content.
        // Historical version-4 actions and already committed outboxes remain valid on retry.
        if (conversationId.isBlank() || clientId.isBlank() ||
            MlsSilentEventIds.isSilent(clientId) && !MlsSilentEventIds.isAction(plaintext) ||
            media && !MlsMediaContent.valid(plaintext, conversationId, userId, clientId)
        ) return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        val supported = when (plaintext) {
            is MessageContent.Text -> {
                val text = MessageValidator.normalize(plaintext.body)
                MessageValidator.validate(text)?.let { return MlsTextSendOutcome.Failed(it) }
                MessageContent.Text(text)
            }
            is MessageContent.Location -> if (plaintext.point.isValid &&
                (plaintext.label?.let { label ->
                    label.isNotBlank() && label.length <= MAX_MLS_LOCATION_LABEL
                } ?: true)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            is MessageContent.Sticker -> when {
                !media && ((plaintext.art as? StickerArt.Bundled)?.let { StickerIds.isValid(it.id) } == true) -> plaintext
                media && MlsMediaContent.valid(plaintext, conversationId, userId, clientId) -> plaintext
                else -> return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            }
            is MessageContent.Poll -> if (!media && !reaction && !edit && !retract &&
                !pollVote && !groupTitle && !groupPhoto && MlsPollContent.valid(plaintext, clientId)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.InvalidPoll)
            is MessageContent.PollVote -> if (pollVote && !reaction && !edit && !retract &&
                !media && !groupTitle && !groupPhoto && replyTo == null && mentions.isEmpty() &&
                MlsPollContent.validVoteEnvelope(plaintext) &&
                runCatching { Uuid.parse(plaintext.targetMessageId.value).toString() ==
                    plaintext.targetMessageId.value }.getOrDefault(false)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            is MessageContent.Reaction -> if (reaction && !edit && !retract && !media && !groupTitle && !groupPhoto &&
                replyTo == null && mentions.isEmpty() &&
                plaintext.targetMessageId.value.isNotBlank() &&
                (plaintext.emoji?.let { emoji ->
                    MessageActionPolicy.isValidReactionEmoji(emoji) &&
                        MessageActionPolicy.canonicalizeReactionEmoji(emoji) == emoji
                } ?: true)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            is MessageContent.Edit -> if (edit && !reaction && !retract && !media && !groupTitle && !groupPhoto &&
                replyTo == null && mentions.isEmpty() &&
                runCatching { Uuid.parse(plaintext.targetMessageId.value).toString() ==
                    plaintext.targetMessageId.value }.getOrDefault(false) &&
                (plaintext.newText?.let { text ->
                    MessageValidator.validate(text) == null &&
                        MessageValidator.normalize(text) == text
                } ?: true)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            is MessageContent.Retraction -> if (retract && !reaction && !edit && !media &&
                !groupTitle && !groupPhoto && replyTo == null && mentions.isEmpty() &&
                runCatching { Uuid.parse(plaintext.targetMessageId.value).toString() ==
                    plaintext.targetMessageId.value }.getOrDefault(false)
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            is MessageContent.System -> if (!media && replyTo == null && mentions.isEmpty() &&
                plaintext.event.actorName.isEmpty() && plaintext.event.memberName.isEmpty() &&
                (groupTitle && !groupPhoto &&
                    plaintext.event.kind == GroupMembershipEvent.Kind.TitleChanged &&
                    plaintext.event.newPhoto == null &&
                    plaintext.event.newTitle?.let { normalizedMlsGroupTitle(it) == it } == true ||
                 groupPhoto && !groupTitle &&
                    plaintext.event.kind == GroupMembershipEvent.Kind.PhotoChanged &&
                    plaintext.event.newTitle == null && MlsGroupPhotoInline.valid(plaintext.event.newPhoto))
            ) plaintext else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
            else -> if (media && MlsMediaContent.valid(plaintext, conversationId, userId, clientId)) {
                plaintext
            } else return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        }
        if (replyTo?.thumbnail != null || (replyTo?.text?.length ?: 0) > ReplyPreviewDefaults.MAX_TEXT_LENGTH ||
            mentions.size > MessageMentions.MAX_MENTIONS || mentions.distinct().size != mentions.size ||
            (supported !is MessageContent.Text && mentions.isNotEmpty())
        ) return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        val content = try {
            SealedContent.encodeMls(supported, SealedContent.Context(conversationId, clientId), replyTo, mentions)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        }
        if (content.size > 65_536) {
            content.fill(0)
            return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        }
        return try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                val existing = try {
                    native.preparedForContent(userId, conversationId, clientId, content)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                }
                if (existing == null) {
                    // A local hide can race the earlier UI/source preflight. Reopen the immutable
                    // authenticated target under the SAME lock used by hide/sync before preparing
                    // a new ratchet step. An already committed attempt retries only its exact wire.
                    if (reaction || edit || retract || pollVote) {
                        val targetId = when (supported) {
                            is MessageContent.Reaction -> supported.targetMessageId.value
                            is MessageContent.Edit -> supported.targetMessageId.value
                            is MessageContent.Retraction -> supported.targetMessageId.value
                            is MessageContent.PollVote -> supported.targetMessageId.value
                            else -> return@withLock MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
                        }
                        val original = try {
                            native.authenticatedRecord(userId, conversationId, targetId)
                                ?.takeUnless { it.isHidden }?.toVisibleMessage(conversationId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                        } ?: return@withLock MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
                        if (owner.userId.value != userId) {
                            return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                        }
                        if (reaction && !MessageActionPolicy.canReact(original) ||
                            edit && (editAt == null || editAt < original.sentAt ||
                                !MessageActionPolicy.canEdit(original, UserId(userId), editAt) ||
                                (supported as MessageContent.Edit).newText == null &&
                                    original.content is MessageContent.Text) ||
                            retract && (retractAt == null || retractAt < original.sentAt ||
                                !MessageActionPolicy.canDeleteForEveryone(original, UserId(userId), retractAt))
                        ) return@withLock MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
                        if (pollVote) {
                            // A retraction or local hide since the UI preflight must not prepare
                            // another ratchet step for a poll that is no longer actionable.
                            val projected = try {
                                MlsMessageMutationProjection.apply(native, owner, userId,
                                    conversationId, listOf(original)).single()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                            }
                            val poll = (projected.content as? MessageContent.Poll)?.poll
                            if (poll == null || MlsPollContent.canonicalChoices(poll,
                                    (supported as MessageContent.PollVote).optionIds) != supported.optionIds
                            ) return@withLock MlsTextSendOutcome.Failed(MessageError.ActionNotAllowed)
                        }
                    }
                    // A Welcome or directory alone cannot authorize a new ratchet step. Reopen
                    // the signed tree and compare the active live roster/epoch immediately before
                    // preparation; an independent code comparison is no longer required.
                    val liveMatch = try {
                        verifiedForSend(userId, conversationId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                    if (!liveMatch) return@withLock MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
                    // Do not advance this sender ratchet again while an earlier committed wire may
                    // still be missing from the relay. Re-encrypting a later draft could strand a
                    // peer at a generation gap. The native store MUST enforce this atomically too.
                    val pending = try {
                        native.pending(userId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                    }
                    if (pending.any { it.ownerId != userId }) {
                        return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                    }
                    if (pending.any { it.prepared.conversationId == conversationId }) {
                        return@withLock MlsTextSendOutcome.Failed(MessageError.Network)
                    }
                    val state = try {
                        remote.state(conversationId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        return@withLock MlsTextSendOutcome.Failed(MessageError.Network)
                    }
                    if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                    if (state?.enabled != true) return@withLock MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
                    val matched = try {
                        verifiedAgainstState(userId, conversationId, state)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                    if (!matched) return@withLock MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
                    val prepared = try {
                        native.prepareContent(userId, conversationId, clientId, content, state)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // If native committed just before failing, its exact protected attempt is
                        // discovered on retry; never fabricate another MLS wire here.
                        return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                    }
                    if (!sameAttempt(prepared, userId, conversationId, clientId, state.groupId, state.epoch,
                            state.membershipRevision)
                    ) return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                } else if (existing.ownerId != userId || existing.prepared.conversationId != conversationId ||
                    existing.prepared.clientId != clientId
                ) {
                    return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                }
                if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                when (val result = delivery.sendCommitted(clientId)) {
                    is MlsDeliveryOutcome.Confirmed -> {
                        if (groupTitle || groupPhoto) {
                            // Demotion between preflight and the serialized send may commit the
                            // exact wire without authorizing its title/photo. Never report a
                            // protected metadata edit as complete on that ACK.
                            metadataAckError(userId, conversationId, clientId, result.messageId, supported)
                                ?.let { return@withLock MlsTextSendOutcome.Failed(it) }
                        }
                        if (edit || retract || pollVote) {
                            mutationAckError(userId, conversationId, clientId, result.messageId, supported)
                                ?.let { return@withLock MlsTextSendOutcome.Failed(it) }
                        }
                        // The native acknowledgment has durably attached the server ID/time to local
                        // sealed history. A receive-feed cursor is advanced only on later native open.
                        try {
                            refresh(userId, conversationId)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            // Already delivered: never claim it was not sent or try new ciphertext.
                        }
                        MlsTextSendOutcome.Confirmed(result.messageId)
                    }
                    MlsDeliveryOutcome.SessionChanged -> MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                    MlsDeliveryOutcome.VerificationRequired -> MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
                    MlsDeliveryOutcome.StaleEpoch -> MlsTextSendOutcome.Failed(MessageError.KeyChangedDuringSend)
                    MlsDeliveryOutcome.RetryExactWire -> MlsTextSendOutcome.Failed(MessageError.Network)
                    MlsDeliveryOutcome.NotEnabled, MlsDeliveryOutcome.ProtectedStoreUnavailable ->
                        MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
                    MlsDeliveryOutcome.NoPreparedWire, MlsDeliveryOutcome.ReadbackMissing,
                    MlsDeliveryOutcome.ConfirmationUnknown ->
                        MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
                }
            }
        } finally {
            content.fill(0)
        }
    }

    /** A pending inbox row is only a routing hint. Under the SAME chat receive lock as the
     * visible timeline, authenticate the signed Commit and compare its durable native cursor
     * with the hinted ID/order. The ACK is sent only inside [synchronize] after native merge. */
    suspend fun syncPendingCommit(ownerId: String, conversationId: String, commitId: String,
        deliveryOrder: Long): Boolean {
        if (owner.userId.value != ownerId || conversationId.isBlank() ||
            commitId.isBlank() || deliveryOrder <= 0) return false
        return lockFor(ownerId, conversationId).withLock {
            if (owner.userId.value != ownerId || !native.hasLocalGroup(ownerId, conversationId)) {
                return@withLock false
            }
            val expected = MlsReceiveCursor(deliveryOrder, commitId)
            synchronize(ownerId, conversationId, stopAfter = expected)
            owner.userId.value == ownerId && native.receiveCursor(ownerId, conversationId) == expected
        }
    }

    /** The inbox/list may receive a new wire while the chat screen is closed. Catch up the SAME
     * native receiver and contiguous cursor used by the timeline before opening an in-memory
     * preview. A bad row blocks later wires; no Room plaintext, skip or legacy fallback. */
    suspend fun syncForPreview(conversationId: String) {
        val userId = owner.userId.value ?: throw MlsContentRejected()
        lockFor(userId, conversationId).withLock {
            if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                throw MlsContentRejected()
            }
            synchronize(userId, conversationId)
            if (owner.userId.value != userId) throw MlsContentRejected()
        }
    }

    /** A background push is only a hint. Open the EXACT completed native row, under the same
     * per-chat receiver lock as the timeline. Never show a newer/different message for a delayed
     * push, a hidden row, a self echo, a suppressed event, or a mismatched relay order. */
    suspend fun authenticatedPushMessage(
        conversationId: String, messageId: String, recipientId: String,
        deliveryOrder: Long, allowSync: Boolean,
    ): Message? {
        if (recipientId.isBlank() || owner.userId.value != recipientId ||
            conversationId.isBlank() || messageId.isBlank() || deliveryOrder <= 0
        ) return null
        return try {
            lockFor(recipientId, conversationId).withLock {
                if (owner.userId.value != recipientId || !native.hasLocalGroup(recipientId, conversationId)) {
                    return@withLock null
                }
                var record = native.authenticatedRecord(recipientId, conversationId, messageId)
                if (record == null && allowSync) {
                    // The push can arrive before the normal closed-chat catch-up. A bad wire
                    // blocks the contiguous ratchet instead of being skipped for a preview.
                    synchronize(recipientId, conversationId)
                    record = native.authenticatedRecord(recipientId, conversationId, messageId)
                }
                val opened = record ?: return@withLock null
                if (!native.hasCompleteDeliveryOrder(recipientId, conversationId)) {
                    // Timeline compatibility can project v12 sender ACKs by timestamp. An OS
                    // preview must not guess an event order while any native order is missing.
                    return@withLock null
                }
                val latest = native.receiveCursor(recipientId, conversationId)
                if (!isLatestVisiblePush(recipientId, conversationId, messageId, deliveryOrder, latest)) {
                    // A newer visible row, Commit, incomplete history or unverified action keeps
                    // the generic notification. A later *authenticated silent action* alone does
                    // not make a reply's already opened text unfit for this push.
                    return@withLock null
                }
                if (owner.userId.value != recipientId || opened.messageId != messageId ||
                    opened.conversationId != conversationId || opened.deliveryOrder != deliveryOrder ||
                    opened.senderId == recipientId || opened.isHidden
                ) return@withLock null
                val visible = opened.toVisibleMessage(conversationId) ?: return@withLock null
                if (visible.content is MessageContent.System || visible.content is MessageContent.Reaction ||
                    visible.content is MessageContent.Edit || visible.content is MessageContent.Retraction ||
                    visible.content is MessageContent.PollVote || visible.content == MessageContent.Deleted ||
                    visible.content is MessageContent.Encrypted
                ) return@withLock null
                // The receive cursor is already the pushed row: there cannot be a later
                // authenticated edit/retraction/vote to project. Avoid paging all native history
                // on the common background-push path; FCM has only a short execution window.
                // A later silent action still takes the full protected-history projection below.
                val projected = if (latest?.deliveryOrder == deliveryOrder) visible else {
                    MlsMessageMutationProjection.apply(native, owner, recipientId,
                        conversationId, listOf(visible)).single()
                }
                if (owner.userId.value != recipientId || projected.content == MessageContent.Deleted) null
                else projected
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // No native/authenticated row means generic wording, NEVER an older relay preview.
            null
        }
    }

    /** A fast reply may be followed by an edit/reaction/vote before FCM wakes this device.
     * The receive cursor then points to that silent action, not the reply. Only a short, gap-free
     * suffix of *native-opened* UUIDv8 silent actions can separate the exact pushed message from
     * that cursor. A newer visible row, hidden row, Commit or incomplete order stays generic.
     * This is only a display decision: read/clear still use the pushed message's own boundary. */
    private suspend fun isLatestVisiblePush(
        ownerId: String, conversationId: String, messageId: String,
        deliveryOrder: Long, cursor: MlsReceiveCursor?,
    ): Boolean {
        if (cursor == null || cursor.deliveryOrder < deliveryOrder) return false
        if (cursor.deliveryOrder == deliveryOrder) return cursor.messageId == messageId
        val newer = cursor.deliveryOrder - deliveryOrder
        if (newer > MAX_PUSH_SILENT_LOOKAHEAD) return false
        val count = (newer + 1).toInt()
        val records = native.historyByDeliveryOrder(ownerId, conversationId, beforeOrder = null, limit = count)
        if (records.size != count) return false
        for ((index, record) in records.withIndex()) {
            val expectedOrder = cursor.deliveryOrder - index
            if (record.deliveryOrder != expectedOrder || record.conversationId != conversationId ||
                record.isHidden || (index == 0 && record.messageId != cursor.messageId)
            ) return false
            if (expectedOrder == deliveryOrder) return record.messageId == messageId
            if (!MlsSilentEventIds.isSilent(record.clientId) ||
                record.toVisibleMessage(conversationId)?.content?.let(MlsSilentEventIds::isAction) != true
            ) return false
        }
        return false
    }

    /** Try the already-published initial Welcome on the installation that is opening the chat.
     * A missing vault, absent invitation or invalid envelope is never permission to synthesize a
     * group or ACK a device. The server authenticates this installation's session on fetch; the
     * native receiver checks pins, target package and MLS tree before its durable join/receipt.
     * A new installation not present at birth still needs a real signed Add Commit. */
    private suspend fun joinPublishedInitialWelcome(userId: String, conversationId: String) {
        val receiver = initialReceiver ?: return
        val installed = installationId ?: return
        val localVault = hasLocalVault ?: return
        if (owner.userId.value != userId) return
        try {
            if (native.hasLocalGroup(userId, conversationId)) return
            if (!localVault(userId) || owner.userId.value != userId) return
            val deviceId = installed().takeIf { it.isNotBlank() } ?: return
            if (owner.userId.value != userId) return
            receiver.receive(conversationId, deviceId)
            // A successful native join emits a separate local hint. The timeline still opens
            // only by reading authenticated history from this same owner-bound native store.
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            log.w { "MLS initial Welcome could not be joined while opening this chat" }
        }
    }

    /** A StateFlow subscription starts once for an already-online chat, then on each reconnect.
     * Never treat account login or an unprovisioned vault as permission to create an MLS group. */
    private suspend fun joinPublishedSuccessorWelcome(userId: String, conversationId: String) {
        val receiver = epochWelcomeReceiver ?: return
        val installed = installationId ?: return
        val localVault = hasLocalVault ?: return
        if (owner.userId.value != userId) return
        try {
            if (native.hasLocalGroup(userId, conversationId) || !localVault(userId) ||
                owner.userId.value != userId) return
            val deviceId = installed().takeIf { it.isNotBlank() } ?: return
            if (owner.userId.value != userId) return
            receiver.synchronize(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The foreground inbox retries an unavailable RPC or invalid Welcome; no fallback.
        }
    }

    /** Read only from native protected history when offline. On reconnect or a realtime signal,
     * consume server wires in ascending order so one bad row cannot be skipped by the ratchet. */
    fun observe(
        conversationId: ConversationId,
        changes: Flow<Unit>,
        isOnline: StateFlow<Boolean>,
    ): Flow<AppResult<MessageTimeline, MessageError>> = channelFlow {
        val userId = owner.userId.value ?: run {
            send(AppResult.Failure(MessageError.SessionExpired))
            return@channelFlow
        }
        val key = key(userId, conversationId.value)
        val retryPending = MutableStateFlow(false)
        // Remote restore is independent of the native ratchet. A local chat opens immediately;
        // a fresh installation can receive read-only older history while waiting for a Welcome.
        if (archive != null) launch {
            var reportedUnavailable = false
            while (currentCoroutineContext().isActive && owner.userId.value == userId) {
                if (isOnline.value) try {
                    refreshRecoveredView(userId, conversationId.value)
                    reportedUnavailable = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: MlsHistoryArchiveRejected) {
                    // A second device may have invalidated the manifest after this chat opened.
                    // Previously recovered plaintext is no longer an authorized visible page.
                    clearRecoveredView(userId, conversationId.value)
                } catch (_: MlsHistoryArchiveUnavailable) {
                    clearRecoveredView(userId, conversationId.value)
                } catch (_: Exception) {
                    if (!reportedUnavailable) {
                        log.w { "MLS history archive unavailable; no unverified history will be shown" }
                        reportedUnavailable = true
                    }
                }
                // Poll even after a successful restore: another installation can erase a
                // previously cached row. Do not require a QR/pairing step or trust relay text.
                delay(45.seconds)
            }
        }
        launch {
            windows.map { it[key] }.filterNotNull().distinctUntilChanged().collect { window ->
                if (owner.userId.value == userId) send(AppResult.Success(
                    MessageTimeline(UserId(userId), window.items, hasOlderMessages = window.hasOlder, isLoaded = true),
                ))
            }
        }
        // A recipient can open the chat before the periodic foreground inbox pass. Fetch only
        // this installation's stored Welcome and accept it through the normal native verifier;
        // the author does not need to be online for this join or for an epoch-1 send.
        if (isOnline.value) joinPublishedInitialWelcome(userId, conversationId.value)
        try {
            lockFor(userId, conversationId.value).withLock { refresh(userId, conversationId.value) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS local history unavailable on open: ${safeMlsNativeStatus(error)}" }
            retryPending.value = true
            if (recoveredViews.value[key].isNullOrEmpty()) {
                send(AppResult.Failure(MessageError.DecryptionFailed))
            }
        }
        // A successor Add/Welcome is not this chat's initial Welcome: this new device was
        // absent at birth. Scan from the same native-first foreground receiver on open AND
        // reconnect, without blocking read-only recovered history or treating Room as MLS proof.
        if (epochWelcomeReceiver != null) launch {
            isOnline.filter { it }.collect {
                if (owner.userId.value == userId) {
                    joinPublishedSuccessorWelcome(userId, conversationId.value)
                }
            }
        }
        // A Commit broadcast can arrive BEFORE the target accepts its Welcome. Realtime does
        // not emit again when the local native join finishes, and server activation may follow
        // later. Retry only a failing *open* timeline while subscribed; a good chat does not
        // poll the relay or reread its ratchet. Reconnect/sign-out still use the existing flow.
        val recovery = flow {
            while (currentCoroutineContext().isActive) {
                delay(15.seconds)
                if (retryPending.value) emit(Unit)
            }
        }
        val joinedLocally = nativeJoins.filter { it == (userId to conversationId.value) }.map { Unit }
        combine(
            merge(changes.onStart { emit(Unit) }, joinedLocally, recovery),
            isOnline,
        ) { _, online -> online }.collect { online ->
            if (!online || owner.userId.value != userId) return@collect
            try {
                lockFor(userId, conversationId.value).withLock {
                    if (retryPending.value) joinPublishedInitialWelcome(userId, conversationId.value)
                    synchronize(userId, conversationId.value)
                    refresh(userId, conversationId.value)
                }
                retryPending.value = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsContentRejected) {
                retryPending.value = true
                if (recoveredViews.value[key].isNullOrEmpty()) send(AppResult.Failure(MessageError.DecryptionFailed))
            } catch (_: MlsServerOrderRejected) {
                retryPending.value = true
                if (recoveredViews.value[key].isNullOrEmpty()) send(AppResult.Failure(MessageError.DecryptionFailed))
            } catch (error: Exception) {
                retryPending.value = true
                val failure = error.toRemoteFailure()
                log.w { "MLS timeline sync failed: ${when (failure) {
                    RemoteFailure.Network -> "relay transport"
                    RemoteFailure.SessionExpired -> "expired session"
                    is RemoteFailure.Domain -> "relay refusal"
                    RemoteFailure.Unknown -> "native or unclassified relay failure"
                }}" }
                if (failure == RemoteFailure.SessionExpired || recoveredViews.value[key].isNullOrEmpty()) {
                    send(AppResult.Failure(mlsTimelineError(failure)))
                }
            }
        }
    }

    /**
     * Content already opened from authenticated native history, scoped to the current owner.
     * Forwarding may re-encrypt these file-free bytes for another MLS group; never look up the
     * server's legacy message table or accept a merely optimistic/local uncommitted draft.
     */
    fun loadedMessage(messageId: String): Message? = owner.userId.value?.let { loadedMessage(messageId, it) }

    private fun loadedMessage(messageId: String, userId: String): Message? {
        if (owner.userId.value != userId) return null
        val matches = windows.value.asSequence()
            .filter { (windowKey, _) -> windowKey.startsWith("$userId/") }
            .flatMap { (_, window) -> window.items.asSequence() }
            .filter { it.id.value == messageId }
            .take(2).toList()
        return matches.singleOrNull()?.takeIf { owner.userId.value == userId }
    }

    /** A forward/edit/reaction requires BOTH the previously opened UI row and a fresh exact
     * native history lookup under current owner/pins, including any later sealed mutations.
     * Locally hidden rows, a locked vault or a changed binding never authorize a legacy RPC. */
    suspend fun authenticatedForwardSource(messageId: String, expectedOwnerId: String): Message? {
        val cached = loadedMessage(messageId, expectedOwnerId) ?: return null
        val conversationId = cached.conversationId.value
        return try {
            lockFor(expectedOwnerId, conversationId).withLock {
                if (owner.userId.value != expectedOwnerId ||
                    !native.hasLocalGroup(expectedOwnerId, conversationId)
                ) return@withLock null
                val record = native.authenticatedRecord(expectedOwnerId, conversationId, messageId)
                    ?.takeUnless { it.isHidden } ?: return@withLock null
                if (record.messageId != messageId) throw MlsContentRejected()
                val fresh = record.toVisibleMessage(conversationId) ?: return@withLock null
                // A reaction is a separate signed event, not a mutation of the original
                // protected sender row. Recompute it before comparing with the UI window.
                val projected = MlsMessageMutationProjection.apply(native, owner, expectedOwnerId,
                    conversationId, listOf(fresh)).single()
                projected.takeIf { it == cached && owner.userId.value == expectedOwnerId }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** A local personal preference, never an MLS event or a legacy star RPC. A chat message
     * must already be opened in this owner's native timeline; the starred screen can unstar an
     * older message only after loading an authenticated native star page. The native store checks
     * the exact completed row and current group pins again inside its SQLCipher transaction. */
    suspend fun setStarred(messageId: String, starred: Boolean): AppResult<Unit, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val conversationId = loadedMessage(messageId, userId)?.conversationId?.value
            ?: starredIndex.value["$userId/$messageId"]
            ?: return AppResult.Failure(MessageError.ActionNotAllowed)
        return try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                native.setStarred(userId, conversationId, messageId, starred)
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                val windowKey = key(userId, conversationId)
                windows.update { current ->
                    val window = current[windowKey] ?: return@update current
                    current + (windowKey to window.copy(items = window.items.map { message ->
                        if (message.id.value == messageId) message.copy(isStarred = starred) else message
                    }))
                }
                starredIndex.update { current ->
                    if (starred) current + ("$userId/$messageId" to conversationId)
                    else current - "$userId/$messageId"
                }
                AppResult.Success(Unit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.EncryptionFailed)
        }
    }

    /** Read status from protected native flags and the CURRENT server, never a toast/cache.
     * A locked vault or failed server read must not produce a false confirmation. */
    suspend fun historyErasureStatus(conversationId: String, online: Boolean): HistoryErasureStatus {
        val userId = owner.userId.value ?: return HistoryErasureStatus.Unavailable
        val eraser = archive ?: return HistoryErasureStatus.Unavailable
        return try {
            val result = eraser.erasureStatus(conversationId, online)
            if (owner.userId.value == userId) result else HistoryErasureStatus.Unavailable
        } catch (cancelled: CancellationException) {
            // The coordinator also uses cancellation to abort an account switch. Keep the
            // status observer alive for the next account; propagate real coroutine cancellation.
            if (!currentCoroutineContext().isActive) throw cancelled
            HistoryErasureStatus.Unavailable
        } catch (_: Exception) {
            HistoryErasureStatus.Unavailable
        }
    }

    /** One native conversation's already opened selection only. A successful return means the
     * owner-only archive tombstone was read back; local hide alone returns ArchiveErasurePending. The
     * protected local flag survives offline/restart so the foreground worker can retry it. */
    suspend fun hideForMe(
        messageIds: List<String>, remoteAvailable: Boolean = true,
    ): AppResult<Unit, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (messageIds.size !in 1..100 || messageIds.distinct().size != messageIds.size) {
            return AppResult.Failure(MessageError.ActionNotAllowed)
        }
        val conversationId = messageIds.map { loadedMessage(it, userId)?.conversationId?.value }
            .distinct().singleOrNull() ?: return AppResult.Failure(MessageError.ActionNotAllowed)
        val ids = messageIds.toSet()
        val local: AppResult<Unit, MessageError> = try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                if (messageIds.any { loadedMessage(it, userId)?.conversationId?.value != conversationId }) {
                    return@withLock AppResult.Failure(MessageError.ActionNotAllowed)
                }
                native.hideForMe(userId, conversationId, messageIds)
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                val windowKey = key(userId, conversationId)
                // Local masking takes effect immediately, even if the backup is unavailable.
                recoveredViews.update { current ->
                    val recovered = current[windowKey] ?: return@update current
                    current + (windowKey to recovered.filterNot { it.id.value in ids })
                }
                windows.update { current ->
                    val window = current[windowKey] ?: return@update current
                    current + (windowKey to window.copy(items = window.items.filterNot { it.id.value in ids }))
                }
                starredIndex.update { current -> current - ids.map { "$userId/$it" }.toSet() }
                try {
                    refresh(userId, conversationId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The protected local mask has already committed.
                }
                AppResult.Success(Unit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return AppResult.Failure(MessageError.EncryptionFailed)
        }
        if (local is AppResult.Failure) return local
        val eraser = archive ?: return AppResult.Failure(MessageError.ArchiveErasurePending)
        if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
        if (!remoteAvailable) return AppResult.Failure(MessageError.ArchiveErasurePending)
        return try {
            eraser.eraseHidden(conversationId, messageIds, expectedOwnerId = userId)
            if (owner.userId.value == userId) AppResult.Success(Unit)
            else AppResult.Failure(MessageError.SessionExpired)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A lost response, revoked session or unavailable key is not a confirmed deletion.
            // The next foreground pass reads the durable native hide and retries the tombstone.
            log.w { "MLS history archive erasure pending; local hide is already committed" }
            if (owner.userId.value == userId) AppResult.Failure(MessageError.ArchiveErasurePending)
            else AppResult.Failure(MessageError.SessionExpired)
        }
    }

    /** Pages from protected, account-bound history. Every row is revalidated through the same
     * sealed-content opener as the chat timeline before it can enter the global starred screen. */
    suspend fun starred(before: MessageCursor?, limit: Int): AppResult<List<Message>, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        if (limit !in 1..100) return AppResult.Failure(MessageError.ActionNotAllowed)
        return try {
            val rows = if (hasLocalVault?.invoke(userId) == false) emptyList()
                else native.starred(userId, before?.let { MlsHistoryCursor(it.sentAt, it.messageId.value) }, limit)
            if (rows.size > limit || rows.map { it.messageId }.distinct().size != rows.size ||
                rows.any { !it.isStarred || it.isHidden || before != null && (
                    it.createdAt > before.sentAt || it.createdAt == before.sentAt &&
                        it.messageId >= before.messageId.value
                ) } || rows.zipWithNext().any { (newer, older) ->
                    newer.createdAt < older.createdAt || newer.createdAt == older.createdAt &&
                        newer.messageId <= older.messageId
                }
            ) throw MlsContentRejected()
            val base = rows.mapNotNull { it.toVisibleMessage(it.conversationId) }
                .filterNot { it.content is MessageContent.Reaction || it.content is MessageContent.Edit ||
                    it.content is MessageContent.Retraction || it.content is MessageContent.PollVote }
            val projected = mutableMapOf<String, Message>()
            for ((conversationId, selected) in base.groupBy { it.conversationId.value }) {
                for (message in MlsMessageMutationProjection.apply(native, owner, userId,
                    conversationId, selected)) projected[message.id.value] = message
            }
            if (owner.userId.value != userId) return AppResult.Failure(MessageError.SessionExpired)
            val opened = base.map { projected.getValue(it.id.value) }
            starredIndex.update { current ->
                current + opened.associate { "$userId/${it.id.value}" to it.conversationId.value }
            }
            AppResult.Success(opened)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.DecryptionFailed)
        }
    }

    /** A read receipt may reference only this owner's completed MLS history, not a server ID or
     * stale Room row. Unlike visible history, this exact authenticated lookup still includes a
     * locally hidden row: a pending read/clear boundary must survive delete-for-me and restart.
     * Null means the native vault is unavailable, false means no completed record exists. */
    suspend fun hasAuthenticatedMessage(conversationId: String, messageId: String,
        allowSuppressedTitle: Boolean = false): Boolean? {
        val userId = owner.userId.value ?: return null
        if (conversationId.isBlank() || messageId.isBlank()) return false
        return try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock null
                if (!native.hasLocalGroup(userId, conversationId)) return@withLock false
                val record = native.authenticatedRecord(userId, conversationId, messageId)
                    ?: return@withLock if (owner.userId.value == userId) false else null
                if (record.messageId != messageId) throw MlsContentRejected()
                val visible = record.toVisibleMessage(conversationId)
                if (owner.userId.value == userId) {
                    (visible != null && visible.content !is MessageContent.Reaction &&
                        visible.content !is MessageContent.Edit &&
                        visible.content !is MessageContent.Retraction &&
                        visible.content !is MessageContent.PollVote) || allowSuppressedTitle
                } else null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /** A notification's Mark as read is bounded to the ONE message the panel actually showed.
     * The ordinary chat read uses the newest cursor, which may now be newer than this notification
     * and would accidentally acknowledge messages the user has not seen. No server ID or push
     * order alone authorizes a read: reopen the exact owner-bound native row and its receive cursor. */
    suspend fun notificationReadBoundary(
        conversationId: String, messageId: String, ownerId: String, deliveryOrder: Long,
    ): MlsReadBoundary {
        if (ownerId.isBlank() || conversationId.isBlank() || messageId.isBlank() || deliveryOrder <= 0 ||
            owner.userId.value != ownerId
        ) return MlsReadBoundary.Unavailable
        return try {
            lockFor(ownerId, conversationId).withLock {
                if (owner.userId.value != ownerId || !native.hasLocalGroup(ownerId, conversationId) ||
                    !native.hasCompleteDeliveryOrder(ownerId, conversationId)
                ) return@withLock MlsReadBoundary.Unavailable
                val record = native.authenticatedRecord(ownerId, conversationId, messageId)
                    ?: return@withLock MlsReadBoundary.Invalid
                if (record.messageId != messageId || record.conversationId != conversationId ||
                    record.deliveryOrder != deliveryOrder || record.senderId == ownerId || record.isHidden
                ) return@withLock MlsReadBoundary.Invalid
                val visible = record.toVisibleMessage(conversationId) ?: return@withLock MlsReadBoundary.Invalid
                if (visible.content is MessageContent.System || visible.content is MessageContent.Reaction ||
                    visible.content is MessageContent.Edit || visible.content is MessageContent.Retraction ||
                    visible.content is MessageContent.PollVote || visible.content == MessageContent.Deleted ||
                    visible.content is MessageContent.Encrypted
                ) return@withLock MlsReadBoundary.Invalid
                val cursor = native.receiveCursor(ownerId, conversationId)
                    ?: return@withLock MlsReadBoundary.Unavailable
                if (cursor.deliveryOrder < deliveryOrder || owner.userId.value != ownerId) {
                    MlsReadBoundary.Unavailable
                } else MlsReadBoundary.Ready(MessageId(messageId), deliveryOrder)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            MlsReadBoundary.Unavailable
        }
    }

    /** A read boundary is the last contiguous native receive, not the newest timestamp in the
     * visible timeline. Transaction-start timestamps and delivery order can disagree. The UI ID
     * and the cursor ID must BOTH exist in authenticated protected history for this owner/chat. */
    suspend fun readBoundary(conversationId: String, requestedMessageId: String): MlsReadBoundary {
        val userId = owner.userId.value ?: return MlsReadBoundary.Unavailable
        when (hasAuthenticatedMessage(conversationId, requestedMessageId)) {
            false -> return MlsReadBoundary.Invalid
            null -> return MlsReadBoundary.Unavailable
            true -> Unit
        }
        val cursor = try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) return@withLock null
                native.receiveCursor(userId, conversationId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return MlsReadBoundary.Unavailable
        if (cursor.deliveryOrder <= 0 || cursor.messageId.isBlank() ||
            hasAuthenticatedMessage(conversationId, cursor.messageId, allowSuppressedTitle = true) != true ||
            owner.userId.value != userId
        ) return MlsReadBoundary.Unavailable
        return MlsReadBoundary.Ready(MessageId(cursor.messageId), cursor.deliveryOrder)
    }

    suspend fun loadOlder(conversationId: String): AppResult<Unit, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        return try {
            lockFor(userId, conversationId).withLock {
                val key = key(userId, conversationId)
                val window = windows.value[key]
                if (window == null) {
                    refresh(userId, conversationId)
                } else if (window.hasOlderNative) {
                    val oldest = window.oldestNative ?: throw MlsContentRejected()
                    // An authenticated but unauthorized title is not a visible chat row. Keep
                    // reading native pages until there are actual messages (or the end of the
                    // vault); a page made solely of suppressed events must not strand the UI.
                    val page = visibleHistoryPage(userId, conversationId, oldest, PAGE_SIZE)
                    if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                    val base = (window.items.filterNot { it.isRecoveredArchive } + page.items)
                        .distinctBy { it.id }
                        .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
                    val nativeItems = MlsMessageMutationProjection.apply(native, owner, userId, conversationId, base)
                    if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                    val recovered = recoveredViews.value[key].orEmpty()
                    val items = mergeRecovered(nativeItems, recovered.take(window.recoveredCount))
                    windows.update { it + (key to Window(items, page.hasOlder, page.oldestNative,
                        window.recoveredCount, recovered.size > window.recoveredCount)) }
                } else if (window.hasOlderRecovered) {
                    val recovered = recoveredViews.value[key].orEmpty()
                    val count = (window.recoveredCount + PAGE_SIZE).coerceAtMost(recovered.size)
                    val items = mergeRecovered(window.items.filterNot { it.isRecoveredArchive },
                        recovered.take(count))
                    windows.update { it + (key to window.copy(items = items, recoveredCount = count,
                        hasOlderRecovered = count < recovered.size)) }
                }
                AppResult.Success(Unit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.DecryptionFailed)
        }
    }

    /** Readable text is built ONLY after the user has selected a destination, from this owner's
     * completed native SQLCipher rows. No relay export, Room cache, media download or app-cache
     * plaintext file. A bound is a refusal, not an incomplete/truncated export. Offline exports
     * contain only this installation's already-completed local history. */
    suspend fun exportLocalTranscript(conversationId: String): AppResult<String, LocalChatExportError> {
        val userId = owner.userId.value ?: return AppResult.Failure(LocalChatExportError.SessionChanged)
        if (conversationId.isBlank()) return AppResult.Failure(LocalChatExportError.Unavailable)
        return try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock AppResult.Failure(LocalChatExportError.SessionChanged)
                if (!native.hasLocalGroup(userId, conversationId)) {
                    return@withLock AppResult.Failure(LocalChatExportError.Unavailable)
                }
                val visible = mutableListOf<Message>()
                var scanned = 0
                var openedBytes = 0L
                var cursor: MlsHistoryCursor? = null
                while (true) {
                    if (owner.userId.value != userId) {
                        return@withLock AppResult.Failure(LocalChatExportError.SessionChanged)
                    }
                    val rows = native.history(userId, conversationId, cursor, PAGE_SIZE)
                    if (rows.size > PAGE_SIZE) throw MlsContentRejected()
                    if (scanned + rows.size > MlsLocalTranscript.MAX_ROWS) throw MlsLocalTranscript.TooLarge()
                    scanned += rows.size
                    for (row in rows) {
                        openedBytes += row.content.size
                        if (openedBytes > MlsLocalTranscript.MAX_OPENED_CONTENT_BYTES) {
                            throw MlsLocalTranscript.TooLarge()
                        }
                        val position = MlsHistoryCursor(row.createdAt, row.messageId)
                        if (row.isHidden || cursor != null && (position.createdAt > cursor.createdAt ||
                            position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                        ) throw MlsContentRejected()
                        val message = row.toVisibleMessage(conversationId)
                        cursor = position
                        if (message != null && message.content !is MessageContent.Reaction &&
                            message.content !is MessageContent.Edit &&
                            message.content !is MessageContent.Retraction &&
                            message.content !is MessageContent.PollVote) visible += message
                    }
                    if (rows.size < PAGE_SIZE) break
                    yield()
                }
                val projected = MlsMessageMutationProjection.apply(native, owner, userId,
                    conversationId, visible)
                if (owner.userId.value != userId) {
                    return@withLock AppResult.Failure(LocalChatExportError.SessionChanged)
                }
                val text = MlsLocalTranscript.render(conversationId, projected)
                if (owner.userId.value != userId) AppResult.Failure(LocalChatExportError.SessionChanged)
                else AppResult.Success(text)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: MlsLocalTranscript.TooLarge) {
            AppResult.Failure(LocalChatExportError.TooLarge)
        } catch (_: Exception) {
            AppResult.Failure(LocalChatExportError.Unavailable)
        }
    }

    /** Local-only search through native-authenticated, SQLCipher-backed history. The query is
     * never sent to Supabase, included in a widget snapshot or persisted as Room plaintext.
     * A page scans at most 500 rows; nextCursor is the last INSPECTED row, not the last match,
     * so gaps in sparse results cannot repeat or omit rows across page requests. */
    suspend fun search(
        conversationId: String, query: String, after: MessageCursor?,
    ): AppResult<SearchPage<Message, MessageCursor>, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        val term = MessageSearchText.normalizeQuery(query).takeIf { it.isNotEmpty() }
            ?: return AppResult.Failure(MessageError.ActionNotAllowed)
        return try {
            lockFor(userId, conversationId).withLock {
                if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                if (!native.hasLocalGroup(userId, conversationId)) {
                    return@withLock AppResult.Failure(MessageError.EncryptionFailed)
                }
                val matches = mutableListOf<Message>()
                var cursor = after?.let { MlsHistoryCursor(it.sentAt, it.messageId.value) }
                var scanned = 0
                var more = false
                do {
                    val count = minOf(PAGE_SIZE, MAX_SEARCH_SCAN - scanned)
                    val batch = native.history(userId, conversationId, cursor, count)
                    if (batch.size > count) throw MlsContentRejected()
                    more = batch.size == count
                    val candidates = mutableListOf<Pair<MlsHistoryCursor, Message>>()
                    for (row in batch) {
                        val position = MlsHistoryCursor(row.createdAt, row.messageId)
                        if (cursor != null && (position.createdAt > cursor.createdAt ||
                            position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                        ) throw MlsContentRejected()
                        val message = row.toVisibleMessage(conversationId)
                        cursor = position
                        scanned++
                        if (message != null && message.content !is MessageContent.Reaction &&
                            message.content !is MessageContent.Edit &&
                            message.content !is MessageContent.Retraction &&
                            message.content !is MessageContent.PollVote
                        ) candidates += position to message
                    }
                    val projected = MlsMessageMutationProjection.apply(native, owner, userId,
                        conversationId, candidates.map { it.second })
                    for ((index, message) in projected.withIndex()) {
                        if (MessageSearchText.matches(message, term)) matches += message
                        if (matches.size == SEARCH_PAGE_SIZE) {
                            if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                            // Rows after this match were only inspected for projection. Revisit
                            // them on the next page; a cursor at the batch end would skip hits.
                            val position = candidates[index].first
                            return@withLock AppResult.Success(SearchPage(
                                items = matches,
                                nextCursor = MessageCursor(position.createdAt, MessageId(position.messageId)),
                                hasMore = true,
                            ))
                        }
                    }
                } while (more && scanned < MAX_SEARCH_SCAN && owner.userId.value == userId)
                if (owner.userId.value != userId) AppResult.Failure(MessageError.SessionExpired)
                else AppResult.Success(SearchPage(
                    items = matches,
                    nextCursor = if (more && cursor != null) MessageCursor(cursor.createdAt, MessageId(cursor.messageId))
                        else null,
                    hasMore = more,
                ))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.DecryptionFailed)
        }
    }

    /** Explicit native self-update for the unchanged pinned roster. No membership edit or send
     * permit is inferred. A timeout always reloads the SAME SQLCipher Commit, never a new wire. */
    /** Local-only availability hint for a recovery button. A stale/missing group never exposes
     * codes or prepares a new Commit through this read; owner changes invalidate the answer. */
    suspend fun hasPendingRotation(conversationId: String): Boolean {
        val userId = owner.userId.value ?: return false
        val epoch = epochNative ?: return false
        if (conversationId.isBlank()) return false
        return try {
            val pending = epoch.pendingRotations(userId)
            owner.userId.value == userId && pending.any {
                it.ownerId == userId && it.prepared.conversationId == conversationId &&
                    it.prepared.commitId.isNotBlank()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    suspend fun rotateEpoch(conversationId: String): MlsEpochRotationOutcome =
        rotateEpoch(conversationId, onlyPending = false)

    /** Re-enter only an existing owner-bound native outbox after a lost ACK or process death. */
    suspend fun retryPendingRotation(conversationId: String): MlsEpochRotationOutcome =
        rotateEpoch(conversationId, onlyPending = true)

    private suspend fun rotateEpoch(
        conversationId: String, onlyPending: Boolean,
    ): MlsEpochRotationOutcome {
        val userId = owner.userId.value ?: return MlsEpochRotationOutcome.SessionChanged
        val epoch = epochNative ?: return MlsEpochRotationOutcome.Unavailable
        val transport = epochRemote ?: return MlsEpochRotationOutcome.Unavailable
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsEpochRotationOutcome.Unavailable
        if (conversationId.isBlank()) return MlsEpochRotationOutcome.Unavailable
        return lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                    return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                // Drain old application wires and any earlier Commit before staging a new one.
                synchronize(userId, conversationId)
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                // A manual self-update may not drive an unfinished person/device change.
                // Native also serializes both kinds of Commit in the same owner-bound vault.
                if (membershipNative?.pendingMemberships(userId)?.any {
                        it.intent.conversationId == conversationId
                    } == true) return@withLock MlsEpochRotationOutcome.Conflict
                val pending = epoch.pendingRotations(userId).filter {
                    it.prepared.conversationId == conversationId
                }
                if (pending.size > 1 || pending.any { it.ownerId != userId }) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                val prepared = pending.singleOrNull()?.prepared ?: run {
                    if (onlyPending) return@withLock MlsEpochRotationOutcome.Unavailable
                    val state = remote.state(conversationId)
                        ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                    if (!state.enabled || state.epoch <= 0 || state.epoch >= Long.MAX_VALUE) {
                        return@withLock MlsEpochRotationOutcome.Unavailable
                    }
                    if (state.transitionPending) return@withLock MlsEpochRotationOutcome.Conflict
                    // This is a protocol rotation, not a text/media send. It neither compares
                    // identities nor grants trust: the live multi-device send policy is separate.
                    epoch.prepareRotation(userId, conversationId, Uuid.random().toString(), state).prepared
                }
                if (owner.userId.value != userId || prepared.senderDeviceId != device ||
                    prepared.conversationId != conversationId || prepared.commitId.isBlank() ||
                    prepared.groupId.isBlank() || prepared.fromEpoch <= 0 ||
                    prepared.fromEpoch >= Long.MAX_VALUE || prepared.membershipRevision <= 0 ||
                    prepared.fromMembershipRevision != prepared.membershipRevision ||
                    prepared.roster.size !in 1..256 || prepared.fromRoster != prepared.roster ||
                    prepared.wireVersion != 1 || prepared.commitWire.isBlank() ||
                    prepared.welcomeWire != null || prepared.welcomeRecipients.isNotEmpty()
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val confirmed = transport.confirm(conversationId, prepared.commitId, device)
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                val published = if (confirmed != null) confirmed else try {
                    transport.publish(prepared)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    transport.confirm(conversationId, prepared.commitId, device)
                        ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                }
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                if (!matchesRotation(userId, prepared, published)) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                // This consumes the ordered event via native OpenMLS BEFORE ACK. A relay receipt
                // cannot merge a ratchet; a lost ACK is retried from native unacked_rotations.
                synchronize(userId, conversationId)
                if (owner.userId.value != userId ||
                    native.receiveCursor(userId, conversationId).let {
                        it == null || it.deliveryOrder < published.deliveryOrder
                    } || epoch.unacknowledgedRotations(userId).any {
                        it.conversationId == conversationId && it.commitId == prepared.commitId
                    }
                ) return@withLock MlsEpochRotationOutcome.RetryExactCommit
                try {
                    transport.activate(conversationId, prepared.commitId, device)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // An ACK may still be outstanding elsewhere or the response may be lost.
                }
                val state = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (state.enabled && !state.transitionPending &&
                    state.epoch == published.toEpoch && state.groupId == prepared.groupId &&
                    state.membershipRevision == prepared.membershipRevision &&
                    state.roster == prepared.roster &&
                    transport.confirm(conversationId, prepared.commitId, device)
                        ?.takeIf { matchesRotation(userId, prepared, it) }?.activatedAt != null
                ) {
                    epoch.markRotationActivated(userId,
                        MlsRotationReceipt(conversationId, prepared.commitId))
                    return@withLock MlsEpochRotationOutcome.Activated(state.epoch)
                }
                MlsEpochRotationOutcome.AwaitingReceipts
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Any uncertain native/relay outcome retains the immutable outbox for retry.
                MlsEpochRotationOutcome.RetryExactCommit
            }
        }
    }

    private fun matchesRotation(
        ownerId: String, prepared: MlsPreparedEpochCommitDto, row: MlsEpochCommitDto,
    ): Boolean = row.conversationId == prepared.conversationId &&
        row.commitId == prepared.commitId && row.senderId == ownerId &&
        row.senderDeviceId == prepared.senderDeviceId && row.groupId == prepared.groupId &&
        prepared.fromEpoch > 0 && prepared.fromEpoch < Long.MAX_VALUE &&
        row.fromEpoch == prepared.fromEpoch && row.toEpoch == prepared.fromEpoch + 1 &&
        row.fromMembershipRevision == prepared.membershipRevision &&
        row.toMembershipRevision == prepared.membershipRevision &&
        row.fromRoster == prepared.roster && row.toRoster == prepared.roster &&
        row.commitWire == prepared.commitWire && row.welcomeWire == null &&
        row.welcomeRecipients.isEmpty() && row.wireVersion == 1 && row.deliveryOrder > 0

    /** A role is server-visible authorization metadata, not encrypted chat content or an MLS
     * tree transition. Catch up the SAME native receiver as the timeline and serialize with
     * sends and membership changes. Refuse a local unpublished Commit; the SQL RPC additionally
     * checks live signer, exact active roster and server-side pending Commits under a row lock.
     * This operation never calls [verifiedForSend] or changes its separate
     * signed-tree/live-relay send policy. */
    suspend fun updateGroupMemberRole(
        conversationId: String, targetUserId: String, role: String,
    ): MlsGroupRoleOutcome {
        val userId = owner.userId.value ?: return MlsGroupRoleOutcome.SessionChanged
        val transport = groupRoleRemote ?: return MlsGroupRoleOutcome.Unavailable
        val epoch = epochNative ?: return MlsGroupRoleOutcome.Unavailable
        val membership = membershipNative ?: return MlsGroupRoleOutcome.Unavailable
        if (epochRemote == null || conversationId.isBlank() || targetUserId.isBlank() ||
            targetUserId == userId || role !in setOf("admin", "member")
        ) return MlsGroupRoleOutcome.Unavailable
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsGroupRoleOutcome.Unavailable
        return lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId) return@withLock MlsGroupRoleOutcome.SessionChanged
                val localGroup = try {
                    native.hasLocalGroup(userId, conversationId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withLock MlsGroupRoleOutcome.Unavailable
                }
                if (!localGroup) return@withLock MlsGroupRoleOutcome.Unavailable
                synchronize(userId, conversationId)
                if (owner.userId.value != userId) return@withLock MlsGroupRoleOutcome.SessionChanged
                val localPending = try {
                    epoch.pendingRotations(userId).any { it.prepared.conversationId == conversationId } ||
                        membership.pendingMemberships(userId).any { it.intent.conversationId == conversationId }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return@withLock MlsGroupRoleOutcome.Unavailable
                }
                if (localPending) return@withLock MlsGroupRoleOutcome.AwaitingCommit
                val state = remote.state(conversationId)
                    ?: return@withLock MlsGroupRoleOutcome.Unavailable
                if (state.transitionPending) return@withLock MlsGroupRoleOutcome.AwaitingCommit
                if (!state.enabled || state.epoch <= 0 || state.membershipRevision <= 0 ||
                    state.roster.size !in 1..256 || state.roster.none {
                        it.userId == userId && it.deviceId == device && !it.signatureKey.isNullOrBlank()
                    }
                ) return@withLock MlsGroupRoleOutcome.Unavailable
                if (owner.userId.value != userId) return@withLock MlsGroupRoleOutcome.SessionChanged
                val updated = transport.setMemberRole(device, conversationId, targetUserId, role)
                if (owner.userId.value != userId) MlsGroupRoleOutcome.SessionChanged
                else if (updated) MlsGroupRoleOutcome.Updated else MlsGroupRoleOutcome.Unavailable
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsContentRejected) {
                MlsGroupRoleOutcome.Unavailable
            } catch (_: MlsServerOrderRejected) {
                MlsGroupRoleOutcome.Unavailable
            } catch (error: Exception) {
                MlsGroupRoleOutcome.Failed(error)
            }
        }
    }

    /** The user has ALREADY left server-side. A retained device later authors one native
     * Remove Commit for every departed account; no peer approval or fake server MLS wire. */
    suspend fun rekeyDepartedGroupMembers(conversationId: String): MlsEpochRotationOutcome {
        val userId = owner.userId.value ?: return MlsEpochRotationOutcome.SessionChanged
        val membership = membershipNative ?: return MlsEpochRotationOutcome.Unavailable
        val leaves = groupLeaveRemote ?: return MlsEpochRotationOutcome.Unavailable
        val directory = directoryRemote ?: return MlsEpochRotationOutcome.Unavailable
        if (epochRemote == null || groupRemovalRemote == null || conversationId.isBlank()) {
            return MlsEpochRotationOutcome.Unavailable
        }
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsEpochRotationOutcome.Unavailable
        val reserved = lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                    return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                synchronize(userId, conversationId)
                val state = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (!state.enabled || !state.transitionPending || state.epoch <= 0 ||
                    state.membershipRevision <= 0 || state.roster.size !in 2..256
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val departed = leaves.pendingDepartures(device, conversationId)
                if (departed.size !in 1..255 || departed.distinct().size != departed.size ||
                    departed.any { id -> id == userId ||
                        !runCatching { Uuid.parse(id).toString() == id }.getOrDefault(false) } ||
                    departed.size > Int.MAX_VALUE - state.membershipRevision
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val oldAccounts = state.roster.map { it.userId }.toSet()
                val retained = oldAccounts - departed.toSet()
                if (oldAccounts.size != retained.size + departed.size || userId !in retained) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                val live = completeMembershipRoster(directory.fetchDirectory(conversationId), userId, device)
                    ?: return@withLock MlsEpochRotationOutcome.Conflict
                if (owner.userId.value != userId || live.first.map { it.userId }.toSet() != retained ||
                    live.second != state.membershipRevision + departed.size
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val pending = membership.pendingMemberships(userId)
                    .filter { it.intent.conversationId == conversationId }
                if (pending.size > 1 || pending.any { it.ownerId != userId }) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                if (pending.isNotEmpty()) {
                    val intent = pending.single().intent
                    if (intent.groupId != state.groupId || intent.fromEpoch != state.epoch ||
                        intent.fromMembershipRevision != state.membershipRevision ||
                        intent.toMembershipRevision != live.second || intent.toRoster != live.first
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                } else {
                    membership.reserveMembership(userId, conversationId, Uuid.random().toString(),
                        state, live.second, live.first)
                }
                MlsEpochRotationOutcome.RetryExactCommit
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsEpochRotationOutcome.RetryExactCommit
            }
        }
        if (reserved != MlsEpochRotationOutcome.RetryExactCommit) return reserved
        return reconcileMembership(conversationId, onlyPending = true)
    }

    /** Admin removal, or an older peer's authenticated self-leave request. Bind the target
     * and predecessor epoch in native SQLCipher BEFORE the guarded participant mutation;
     * retry only the same immutable intent after an uncertain response. */
    suspend fun removeGroupMember(conversationId: String, targetUserId: String): MlsEpochRotationOutcome {
        val userId = owner.userId.value ?: return MlsEpochRotationOutcome.SessionChanged
        val membership = membershipNative ?: return MlsEpochRotationOutcome.Unavailable
        if (groupRemovalRemote == null || directoryRemote == null || epochRemote == null ||
            targetUserId.isBlank() || targetUserId == userId || conversationId.isBlank()
        ) return MlsEpochRotationOutcome.Unavailable
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsEpochRotationOutcome.Unavailable
        val reserved = lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                    return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                synchronize(userId, conversationId)
                val state = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (!state.enabled || state.epoch <= 0 ||
                    state.membershipRevision <= 0
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val pending = membership.pendingMemberships(userId)
                    .filter { it.intent.conversationId == conversationId }
                if (pending.size > 1 || pending.any { it.ownerId != userId }) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                if (state.roster.none { it.userId == targetUserId }) {
                    // A lost activation response leaves the exact native outbox pending, even
                    // though the server already advanced. Confirm only THAT prior removal; do
                    // not reserve a second ID or infer success from a missing participant alone.
                    val intent = pending.singleOrNull()?.intent
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    val prepared = membership.loadPreparedMembership(userId, conversationId)?.prepared
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    if (intent.groupId != state.groupId || intent.fromEpoch >= Long.MAX_VALUE - 1 ||
                        state.epoch != intent.fromEpoch + 1 ||
                        state.membershipRevision != intent.toMembershipRevision ||
                        state.roster != intent.toRoster || prepared.commitId != intent.commitId ||
                        prepared.fromEpoch != intent.fromEpoch ||
                        prepared.fromMembershipRevision != intent.fromMembershipRevision ||
                        prepared.membershipRevision != intent.toMembershipRevision ||
                        prepared.fromRoster.none { it.userId == targetUserId } ||
                        prepared.fromRoster.filterNot { it.userId == targetUserId } != intent.toRoster
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    return@withLock MlsEpochRotationOutcome.RetryExactCommit
                }
                if (state.roster.size < 2 || state.membershipRevision == Int.MAX_VALUE) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                val desired = state.roster.filterNot { it.userId == targetUserId }
                if (desired.size !in 1..255 ||
                    desired.none { it.userId == userId && it.deviceId == device }
                ) return@withLock MlsEpochRotationOutcome.Conflict
                if (pending.isNotEmpty()) {
                    val intent = pending.single().intent
                    if (intent.groupId != state.groupId || intent.fromEpoch != state.epoch ||
                        intent.fromMembershipRevision != state.membershipRevision ||
                        intent.toMembershipRevision != state.membershipRevision + 1 ||
                        intent.toRoster != desired
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                } else {
                    // An OTHER installation may already own the server reservation. Do not
                    // persist a competing local intent; only our exact earlier ID may resume.
                    if (state.transitionPending) return@withLock MlsEpochRotationOutcome.Conflict
                    val live = completeMembershipRoster(directoryRemote.fetchDirectory(conversationId), userId, device)
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    if (live.first != state.roster || live.second != state.membershipRevision) {
                        return@withLock MlsEpochRotationOutcome.Conflict
                    }
                    membership.reserveMembership(userId, conversationId, Uuid.random().toString(),
                        state, state.membershipRevision + 1, desired)
                }
                MlsEpochRotationOutcome.RetryExactCommit
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsEpochRotationOutcome.RetryExactCommit
            }
        }
        if (reserved != MlsEpochRotationOutcome.RetryExactCommit) return reserved
        // Re-enter on the same per-conversation lock AFTER releasing it. The coordinator
        // performs the idempotent server mutation, then publishes ONLY native-staged bytes.
        return reconcileMembership(conversationId, onlyPending = true)
    }

    /** Preserve the original single-person entry point; the selected accounts below share
     * ONE immutable native MLS Commit and ONE atomic participant mutation. */
    suspend fun addGroupMember(conversationId: String, targetUserId: String): MlsEpochRotationOutcome =
        addGroupMembers(conversationId, listOf(targetUserId))

    /** Add every selected account and its enrolled installations with ONE Commit. The server
     * rechecks the entire prospective roster after SQLCipher reserves the exact Commit ID,
     * BEFORE any single-use KeyPackage is claimed. New signers remain first-observed, NOT
     * independently authenticated; no partial group add or plaintext fallback is allowed. */
    suspend fun addGroupMembers(conversationId: String, targetUserIds: List<String>): MlsEpochRotationOutcome {
        val userId = owner.userId.value ?: return MlsEpochRotationOutcome.SessionChanged
        val membership = membershipNative ?: return MlsEpochRotationOutcome.Unavailable
        val addition = groupAdditionRemote ?: return MlsEpochRotationOutcome.Unavailable
        val directory = directoryRemote ?: return MlsEpochRotationOutcome.Unavailable
        if (epochRemote == null || targetUserIds.size !in 1..99 || conversationId.isBlank() ||
            targetUserIds.distinct().size != targetUserIds.size ||
            targetUserIds.any { target -> target == userId ||
                !runCatching { Uuid.parse(target).toString() == target }.getOrDefault(false) }
        ) return MlsEpochRotationOutcome.Unavailable
        val selected = targetUserIds.toSet()
        val targets = targetUserIds.sorted()
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsEpochRotationOutcome.Unavailable
        val reserved = lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                    return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                synchronize(userId, conversationId)
                val state = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (!state.enabled || state.epoch <= 0 || state.epoch >= Long.MAX_VALUE ||
                    state.membershipRevision <= 0 || state.roster.size !in 1..256
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val pending = membership.pendingMemberships(userId)
                    .filter { it.intent.conversationId == conversationId }
                if (pending.size > 1 || pending.any { it.ownerId != userId }) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                if (state.roster.any { it.userId in selected }) {
                    // The server may have activated while our last response was lost. Only an
                    // EXACT still-pending native intent may re-enter the confirm/mark path; a
                    // different admin's already-added account is not a second addition request.
                    val intent = pending.singleOrNull()?.intent
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    // An activated roster alone cannot identify WHICH accounts this Commit
                    // added. Compare the native saved predecessor, not just the target count:
                    // a selection mixing an old member with a newly added one is NOT ours.
                    val prepared = membership.loadPreparedMembership(userId, conversationId)?.prepared
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    val newlyAdded = intent.toRoster.map { it.userId }.toSet() -
                        prepared.fromRoster.map { it.userId }.toSet()
                    if (prepared.commitId != intent.commitId ||
                        prepared.conversationId != conversationId ||
                        prepared.fromEpoch != intent.fromEpoch ||
                        prepared.fromMembershipRevision != intent.fromMembershipRevision ||
                        prepared.membershipRevision != intent.toMembershipRevision ||
                        prepared.roster != intent.toRoster ||
                        intent.groupId != state.groupId || intent.fromEpoch >= Long.MAX_VALUE - 1 ||
                        state.epoch != intent.fromEpoch + 1 ||
                        intent.toMembershipRevision.toLong() - intent.fromMembershipRevision != targets.size.toLong() ||
                        state.membershipRevision != intent.toMembershipRevision ||
                        state.roster != intent.toRoster || newlyAdded != selected
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    return@withLock MlsEpochRotationOutcome.RetryExactCommit
                }
                if (state.roster.size == 256 ||
                    state.membershipRevision > Int.MAX_VALUE - targets.size) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                if (pending.isNotEmpty()) {
                    val intent = pending.single().intent
                    if (intent.groupId != state.groupId || intent.fromEpoch != state.epoch ||
                        intent.fromMembershipRevision != state.membershipRevision ||
                        intent.toMembershipRevision != state.membershipRevision + targets.size ||
                        intent.toRoster.filterNot { it.userId in selected } != state.roster ||
                        intent.toRoster.map { it.userId }.toSet() -
                            state.roster.map { it.userId }.toSet() != selected
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                } else {
                    if (state.transitionPending) return@withLock MlsEpochRotationOutcome.Conflict
                    val live = completeMembershipRoster(directory.fetchDirectory(conversationId), userId, device)
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    if (live.first != state.roster || live.second != state.membershipRevision) {
                        return@withLock MlsEpochRotationOutcome.Conflict
                    }
                    val planned = try {
                        if (targets.size == 1) addition.plan(device, conversationId, targets.single())
                        else addition.planBatch(device, conversationId, targets)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                        if (remoteCodeOf(error) == RemoteErrorCodes.MLS_PACKAGE_UNAVAILABLE) {
                            // No reservation exists. Do not invent a pending Commit just because
                            // this target must replenish its public one-time packages.
                            return@withLock MlsEpochRotationOutcome.RecipientPackagesUnavailable
                        }
                        throw error
                    }
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    val next = planned.toRoster
                    val newMembers = next.filter { it.userId in selected }
                    if (planned.groupId != state.groupId || planned.fromEpoch != state.epoch ||
                        planned.fromMembershipRevision != state.membershipRevision ||
                        planned.toMembershipRevision != state.membershipRevision + targets.size ||
                        planned.fromRoster != state.roster || next.size !in 2..256 ||
                        next.filterNot { it.userId in selected } != state.roster ||
                        newMembers.map { it.userId }.toSet() != selected ||
                        newMembers.groupBy { it.userId }.values.any { devices ->
                            devices.map { it.revision }.distinct().size != 1
                        } ||
                        newMembers.any { it.revision <= 0 || it.deviceId.isNullOrBlank() ||
                            it.signatureKey.isNullOrBlank() ||
                            it.credentialIdentity != "metochat:mls:v1:${it.userId}:${it.deviceId}" } ||
                        next != next.sortedWith(compareBy(MlsWireRecipientDto::userId,
                            MlsWireRecipientDto::deviceId)) ||
                        next.map { it.userId to it.deviceId }.distinct().size != next.size
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    membership.reserveMembership(userId, conversationId, Uuid.random().toString(),
                        state, planned.toMembershipRevision, next)
                }
                MlsEpochRotationOutcome.RetryExactCommit
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An unknown result after reserve is never permission for a different ID.
                MlsEpochRotationOutcome.RetryExactCommit
            }
        }
        if (reserved != MlsEpochRotationOutcome.RetryExactCommit) return reserved
        return reconcileMembership(conversationId, onlyPending = true)
    }

    /** Reconcile an existing protected roster change. Never interpret a server directory update
     * or a successful ACK as independent identity proof. The native Commit intent is stored
     * BEFORE KeyPackage claims; interrupted claims resume by the same ID. Only an already
     * reserved exact admin intent can run the separate add/remove-account RPC. Device-only
     * updates may start automatically; a person/role change cannot be authorized by this sweep. */
    suspend fun reconcileMembership(conversationId: String): MlsEpochRotationOutcome =
        reconcileMembership(conversationId, onlyPending = false)

    /** Reconcile a direct/group chat after an installation was enrolled or revoked. Called
     * automatically in foreground as well as by the retained internal diagnostic action. The
     * account set and participant revision MUST remain unchanged: adding/removing a person is
     * exclusively the separate admin-authorized group mutation path. */
    suspend fun reconcileDevices(conversationId: String): MlsEpochRotationOutcome =
        reconcileMembership(conversationId, onlyPending = false, devicesOnly = true)

    private suspend fun reconcileMembership(
        conversationId: String, onlyPending: Boolean, devicesOnly: Boolean = false,
    ): MlsEpochRotationOutcome {
        val userId = owner.userId.value ?: return MlsEpochRotationOutcome.SessionChanged
        val membership = membershipNative ?: return MlsEpochRotationOutcome.Unavailable
        val transport = epochRemote ?: return MlsEpochRotationOutcome.Unavailable
        val directory = directoryRemote ?: return MlsEpochRotationOutcome.Unavailable
        val device = installationId?.invoke()?.takeIf { it.isNotBlank() }
            ?: return MlsEpochRotationOutcome.Unavailable
        if (conversationId.isBlank()) return MlsEpochRotationOutcome.Unavailable
        return lockFor(userId, conversationId).withLock {
            try {
                if (owner.userId.value != userId || !native.hasLocalGroup(userId, conversationId)) {
                    return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                val pending = membership.pendingMemberships(userId)
                    .filter { it.intent.conversationId == conversationId }
                if (pending.size > 1 || pending.any { it.ownerId != userId }) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                val state = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                if (!state.enabled || state.epoch <= 0 || state.epoch >= Long.MAX_VALUE ||
                    state.membershipRevision <= 0 || state.roster.size !in 1..256
                ) return@withLock MlsEpochRotationOutcome.Unavailable
                val resumed = pending.singleOrNull()?.intent
                if (devicesOnly && resumed != null) {
                    // An earlier admin add/remove may have an unfinished native attempt.
                    // Device-only reconciliation must NEVER authorize that account mutation,
                    // including after a later, unrelated server epoch has already activated.
                    val before = if (state.epoch > resumed.fromEpoch)
                        membership.loadPreparedMembership(userId, conversationId)?.prepared?.fromRoster
                    else state.roster
                    if (before == null || !deviceOnlyChange(before, resumed.toRoster,
                            resumed.fromMembershipRevision, resumed.toMembershipRevision)) {
                        return@withLock MlsEpochRotationOutcome.Conflict
                    }
                }
                if (resumed != null && state.epoch > resumed.fromEpoch) {
                    // The target may have activated our Commit while we were offline and a
                    // retained member may already have advanced again. A native unconfirmed
                    // outbox blocks processing THAT next signed Commit. Retire only this exact
                    // previously merged, ACKed, activated Commit BEFORE ordered catch-up.
                    val prepared = membership.loadPreparedMembership(userId, conversationId)?.prepared
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    val published = transport.confirm(conversationId, resumed.commitId, device)
                        ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                    if (prepared.commitId != resumed.commitId ||
                        !matchesMembership(userId, prepared, published) ||
                        published.activatedAt == null || state.groupId != prepared.groupId ||
                        state.epoch < published.toEpoch ||
                        native.receiveCursor(userId, conversationId).let {
                            it == null || it.deliveryOrder < published.deliveryOrder ||
                                it.deliveryOrder == published.deliveryOrder &&
                                it.messageId != published.commitId
                        } || MlsRotationReceipt(conversationId, resumed.commitId) in
                            membership.unacknowledgedMemberships(userId)
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    // Native reopens the exact saved group/inbox and verifies its signer. This
                    // marker does NOT authorize a send; subsequent events must still be MLS-
                    // authenticated in delivery order and match the current server header.
                    membership.markMembershipActivated(userId,
                        MlsRotationReceipt(conversationId, resumed.commitId))
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    synchronize(userId, conversationId)
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    return@withLock MlsEpochRotationOutcome.Activated(state.epoch)
                }
                // Native catch-up must precede a NEW epoch. An unpublished exact intent wins
                // after a crash; account mutations remain on the admin-authorized path.
                synchronize(userId, conversationId)
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                val intent = resumed ?: run {
                    if (onlyPending) return@withLock MlsEpochRotationOutcome.Unavailable
                    if (state.transitionPending) return@withLock MlsEpochRotationOutcome.Conflict
                    val directoryRows = directory.fetchDirectory(conversationId)
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    val target = completeMembershipRoster(directoryRows, userId, device)
                        ?: return@withLock MlsEpochRotationOutcome.Conflict
                    if (target.first == state.roster && target.second == state.membershipRevision) {
                        if (!devicesOnly) return@withLock MlsEpochRotationOutcome.Unavailable
                        // The directory matching the relay is NOT proof this installation has
                        // merged the current signed tree. Report "current" only after a fresh
                        // owner-bound native snapshot matches this exact active server state.
                        val identity = native as? MlsNativeIdentityStore
                            ?: return@withLock MlsEpochRotationOutcome.Unavailable
                        val local = identity.localComparisonSnapshot(userId, conversationId)
                        if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                        if (local.roster != state.roster ||
                            MlsDeviceRosterComparison.compare(userId, local, state) == null
                        ) return@withLock MlsEpochRotationOutcome.Conflict
                        return@withLock MlsEpochRotationOutcome.AlreadyCurrent
                    }
                    if (devicesOnly && !deviceOnlyChange(state.roster, target.first,
                            state.membershipRevision, target.second)) {
                        return@withLock MlsEpochRotationOutcome.Conflict
                    }
                    membership.reserveMembership(userId, conversationId, Uuid.random().toString(),
                        state, target.second, target.first).intent
                }
                if (intent.conversationId != conversationId || intent.groupId != state.groupId ||
                    intent.fromEpoch != state.epoch ||
                    intent.fromMembershipRevision != state.membershipRevision ||
                    intent.toMembershipRevision < intent.fromMembershipRevision ||
                    intent.toRoster.count { it.userId == userId && it.deviceId == device } != 1 ||
                    devicesOnly && !deviceOnlyChange(state.roster, intent.toRoster,
                        intent.fromMembershipRevision, intent.toMembershipRevision)
                ) return@withLock MlsEpochRotationOutcome.Conflict
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                // An account removal must match EITHER a person's already completed exit
                // (possibly several exits, one signed native Commit), OR the original admin
                // mutation. An exact persisted native intent is required on both paths.
                val removedAccounts = state.roster.map { it.userId }.toSet() -
                    intent.toRoster.map { it.userId }.toSet()
                if (removedAccounts.isNotEmpty() && !devicesOnly) {
                    val mutation = groupRemovalRemote ?: return@withLock MlsEpochRotationOutcome.Unavailable
                    val departed = groupLeaveRemote?.pendingDepartures(device, conversationId).orEmpty()
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    val accepted = if (departed.isNotEmpty()) {
                        if (departed.size != removedAccounts.size || departed.toSet() != removedAccounts ||
                            departed.distinct().size != departed.size ||
                            state.membershipRevision > Int.MAX_VALUE - departed.size ||
                            intent.toMembershipRevision != state.membershipRevision + departed.size ||
                            intent.toRoster.map { it.userId }.toSet() !=
                                state.roster.map { it.userId }.toSet() - removedAccounts
                        ) return@withLock MlsEpochRotationOutcome.Conflict
                        mutation.reserveDeparted(device, conversationId, intent.commitId,
                            intent.fromEpoch, intent.fromMembershipRevision, intent.toRoster)
                    } else if (removedAccounts.size == 1 &&
                        intent.toMembershipRevision == state.membershipRevision + 1 &&
                        state.roster.filterNot { it.userId == removedAccounts.single() } == intent.toRoster
                    ) mutation.removeMember(device, conversationId, intent.commitId,
                        intent.fromEpoch, intent.fromMembershipRevision,
                        removedAccounts.single(), intent.toRoster)
                    else return@withLock MlsEpochRotationOutcome.Conflict
                    if (!accepted) return@withLock MlsEpochRotationOutcome.RetryExactCommit
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                val addedAccounts = intent.toRoster.map { it.userId }.toSet() -
                    state.roster.map { it.userId }.toSet()
                if (addedAccounts.isNotEmpty() && addedAccounts.size <= 99 &&
                    state.membershipRevision <= Int.MAX_VALUE - addedAccounts.size &&
                    intent.toMembershipRevision == state.membershipRevision + addedAccounts.size &&
                    intent.toRoster.filterNot { it.userId in addedAccounts } == state.roster
                ) {
                    val mutation = groupAdditionRemote ?: return@withLock MlsEpochRotationOutcome.Unavailable
                    val targets = addedAccounts.sorted()
                    val applied = try {
                        if (targets.size == 1) mutation.addMember(device, conversationId,
                            intent.commitId, intent.fromEpoch, intent.fromMembershipRevision,
                            targets.single(), intent.toRoster)
                        else mutation.addMembers(device, conversationId, intent.commitId,
                            intent.fromEpoch, intent.fromMembershipRevision, targets, intent.toRoster)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                        if (remoteCodeOf(error) == RemoteErrorCodes.MLS_PACKAGE_UNAVAILABLE) {
                            // A package disappeared after planning. Keep the EXACT native ID;
                            // a later retry must not mutate another selection or forge success.
                            return@withLock MlsEpochRotationOutcome.RecipientPackagesUnavailable
                        }
                        throw error
                    }
                    if (!applied) return@withLock MlsEpochRotationOutcome.RetryExactCommit
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                }
                val existing = membership.loadPreparedMembership(userId, conversationId)
                val prepared = existing?.prepared ?: run {
                    val rows = directory.fetchDirectory(conversationId)
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    val target = completeMembershipRoster(rows, userId, device)
                    if (target == null || target.first != intent.toRoster ||
                        target.second != intent.toMembershipRevision
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    val newDevices = intent.toRoster.filterNot { added ->
                        state.roster.any { it.userId == added.userId && it.deviceId == added.deviceId }
                    }
                    if (newDevices.any { it.deviceId.isNullOrBlank() || it.signatureKey.isNullOrBlank() }) {
                        return@withLock MlsEpochRotationOutcome.Conflict
                    }
                    // Claim ALL new installations in one server transaction, or none. A later
                    // missing package must not strand an earlier consumed one until it expires.
                    // Native stages a Commit only AFTER checking every returned target row.
                    val claimed = try {
                        when (newDevices.size) {
                            0 -> emptyList()
                            1 -> {
                                val added = newDevices.single()
                                listOf(transport.claimPackage(device, conversationId,
                                    intent.commitId, intent.fromEpoch, added.userId,
                                    requireNotNull(added.deviceId), added.revision,
                                    requireNotNull(added.signatureKey)))
                            }
                            else -> transport.claimPackages(device, conversationId,
                                intent.commitId, intent.fromEpoch, newDevices)
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                        if (remoteCodeOf(error) in setOf(RemoteErrorCodes.MLS_PACKAGE_UNAVAILABLE,
                                RemoteErrorCodes.MLS_NO_PACKAGES)) {
                            // Preserve the SAME native reservation. The server rolled back an
                            // incomplete batch; foreground retry can use replenished packages.
                            return@withLock MlsEpochRotationOutcome.RecipientPackagesUnavailable
                        }
                        throw error
                    }
                    if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                    if (claimed.size != newDevices.size ||
                        claimed.map { it.packageRef }.distinct().size != claimed.size ||
                        newDevices.zip(claimed).any { (added, packageRow) ->
                            packageRow.revision != added.revision ||
                                packageRow.signatureKey != added.signatureKey ||
                                packageRow.credentialIdentity != added.credentialIdentity ||
                                packageRow.keyPackage.isBlank() || packageRow.packageRef.isBlank()
                        }
                    ) return@withLock MlsEpochRotationOutcome.Conflict
                    membership.prepareMembership(userId, conversationId, claimed).prepared
                }
                if (owner.userId.value != userId || prepared.conversationId != conversationId ||
                    prepared.commitId != intent.commitId || prepared.senderDeviceId != device ||
                    prepared.groupId != intent.groupId || prepared.fromEpoch != intent.fromEpoch ||
                    prepared.fromMembershipRevision != intent.fromMembershipRevision ||
                    prepared.membershipRevision != intent.toMembershipRevision ||
                    prepared.roster != intent.toRoster || prepared.fromRoster != state.roster ||
                    prepared.wireVersion != 1 || prepared.commitWire.isBlank() ||
                    (prepared.welcomeWire == null) != prepared.welcomeRecipients.isEmpty()
                ) return@withLock MlsEpochRotationOutcome.Conflict
                val confirmed = transport.confirm(conversationId, prepared.commitId, device)
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                val published = if (confirmed != null) confirmed else try {
                    transport.publish(prepared)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    transport.confirm(conversationId, prepared.commitId, device)
                        ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                }
                if (owner.userId.value != userId) return@withLock MlsEpochRotationOutcome.SessionChanged
                if (!matchesMembership(userId, prepared, published)) {
                    return@withLock MlsEpochRotationOutcome.Conflict
                }
                // Process the *same* server order as every recipient. A relay receipt alone
                // cannot merge the pending native Commit or authorize a message.
                synchronize(userId, conversationId)
                val receipt = MlsRotationReceipt(conversationId, prepared.commitId)
                if (owner.userId.value != userId ||
                    native.receiveCursor(userId, conversationId).let {
                        it == null || it.deliveryOrder < published.deliveryOrder
                    } || receipt in membership.unacknowledgedMemberships(userId)
                ) return@withLock MlsEpochRotationOutcome.RetryExactCommit
                try {
                    transport.activate(conversationId, prepared.commitId, device)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Other members' ACKs may still be outstanding. Keep the exact native outbox.
                }
                val activated = remote.state(conversationId)
                    ?: return@withLock MlsEpochRotationOutcome.RetryExactCommit
                if (activated.enabled && activated.groupId == prepared.groupId &&
                    activated.epoch == published.toEpoch &&
                    activated.membershipRevision == prepared.membershipRevision &&
                    activated.roster == prepared.roster &&
                    transport.confirm(conversationId, prepared.commitId, device)
                        ?.takeIf { matchesMembership(userId, prepared, it) }?.activatedAt != null
                ) {
                    membership.markMembershipActivated(userId, receipt)
                    return@withLock MlsEpochRotationOutcome.Activated(activated.epoch)
                }
                MlsEpochRotationOutcome.AwaitingReceipts
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never abandon the native reservation, claimed packages or committed wire.
                MlsEpochRotationOutcome.RetryExactCommit
            }
        }
    }

    private fun matchesMembership(
        ownerId: String, prepared: MlsPreparedEpochCommitDto, row: MlsEpochCommitDto,
    ): Boolean = row.conversationId == prepared.conversationId &&
        row.commitId == prepared.commitId && row.senderId == ownerId &&
        row.senderDeviceId == prepared.senderDeviceId && row.groupId == prepared.groupId &&
        prepared.fromEpoch > 0 && prepared.fromEpoch < Long.MAX_VALUE &&
        row.fromEpoch == prepared.fromEpoch && row.toEpoch == prepared.fromEpoch + 1 &&
        row.fromMembershipRevision == prepared.fromMembershipRevision &&
        row.toMembershipRevision == prepared.membershipRevision &&
        row.fromRoster == prepared.fromRoster && row.toRoster == prepared.roster &&
        row.commitWire == prepared.commitWire && row.welcomeWire == prepared.welcomeWire &&
        row.welcomeRecipients == prepared.welcomeRecipients &&
        row.wireVersion == 1 && row.deliveryOrder > 0

    /** A device-only Commit may change installation membership, never the account set, signer
     * of a retained installation or group participant revision. Canonical order is required
     * before reserving a new SQLCipher intent, not inferred from a mutable directory response. */
    private fun deviceOnlyChange(
        before: List<MlsWireRecipientDto>, after: List<MlsWireRecipientDto>,
        oldRevision: Int, newRevision: Int,
    ): Boolean {
        if (oldRevision <= 0 || oldRevision != newRevision ||
            before.size !in 1..256 || after.size !in 1..256 || before == after ||
            before.map { it.userId }.toSet() != after.map { it.userId }.toSet()
        ) return false
        val comparator = compareBy(MlsWireRecipientDto::userId, MlsWireRecipientDto::deviceId)
        if (before != before.sortedWith(comparator) || after != after.sortedWith(comparator)) return false
        val old = before.associateBy { it.userId to it.deviceId }
        val next = after.associateBy { it.userId to it.deviceId }
        if (old.size != before.size || next.size != after.size || old.keys == next.keys ||
            (before + after).any { it.userId.isBlank() || it.deviceId.isNullOrBlank() ||
                it.signatureKey.isNullOrBlank() || it.credentialIdentity.isNullOrBlank() ||
                it.revision <= 0 }) return false
        return after.all { member ->
            val previous = old[member.userId to member.deviceId]
            previous == null || (previous.signatureKey == member.signatureKey &&
                previous.credentialIdentity == member.credentialIdentity &&
                member.revision >= previous.revision)
        }
    }

    private fun completeMembershipRoster(
        rows: List<MlsDeviceDirectoryRowDto>, ownerId: String, device: String,
    ): Pair<List<MlsWireRecipientDto>, Int>? {
        if (rows.size !in 1..256) return null
        val revision = rows.first().membershipRevision
        if (revision <= 0 || rows.any { it.membershipRevision != revision }) return null
        val ids = mutableSetOf<Pair<String, String>>()
        val keys = mutableSetOf<String>()
        val roster = rows.map { row ->
            val id = row.deviceId ?: return null
            val key = row.signatureKey ?: return null
            val credential = row.credentialIdentity ?: return null
            if (row.revision <= 0 || key.isBlank() ||
                credential != "metochat:mls:v1:${row.userId}:$id" ||
                !ids.add(row.userId to id) || !keys.add(key)
            ) return null
            MlsWireRecipientDto(row.userId, row.revision, id, key, credential)
        }.sortedWith(compareBy(MlsWireRecipientDto::userId, MlsWireRecipientDto::deviceId))
        if (roster.count { it.userId == ownerId && it.deviceId == device } != 1) return null
        return roster to revision
    }

    /** Resume native committed attempts, never a Room draft. One corrupt/temporarily offline
     * conversation must not starve OTHER pending Commits on a foreground tick. Exact native
     * outboxes survive failures; no app or group ratchet is prepared from this replay. */
    suspend fun resumePending() {
        val userId = owner.userId.value ?: return
        var failed = false
        val attempts = try {
            native.pending(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS pending application listing failed: ${safeMlsNativeStatus(error)}" }
            failed = true
            emptyList()
        }
        for (attempt in attempts) {
            if (owner.userId.value != userId) return
            // A cross-account listing means the native owner boundary failed: stop the
            // entire replay, not just this conversation. A malformed same-owner ID can be
            // left pending while other account-bound chats make progress.
            if (attempt.ownerId != userId) throw MlsContentRejected()
            if (attempt.prepared.clientId.isBlank()) {
                failed = true
                continue
            }
            try {
                val conversationId = attempt.prepared.conversationId
                lockFor(userId, conversationId).withLock {
                    if (delivery.sendCommitted(attempt.prepared.clientId) is MlsDeliveryOutcome.Confirmed) {
                        refresh(userId, conversationId)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w { "MLS pending application delivery failed: ${safeMlsNativeStatus(error)}" }
                failed = true
            }
        }
        // An earlier sender Commit can be native-merged while its relay activation is still
        // waiting for another device's ACK. Only retries that exact durable outbox; no auto-spin.
        val rotations = try {
            epochNative?.pendingRotations(userId).orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS pending rotation listing failed: ${safeMlsNativeStatus(error)}" }
            failed = true
            emptyList()
        }
        for (attempt in rotations) {
            if (owner.userId.value != userId) return
            if (attempt.ownerId != userId) throw MlsContentRejected()
            try {
                rotateEpoch(attempt.prepared.conversationId, onlyPending = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w { "MLS pending rotation delivery failed: ${safeMlsNativeStatus(error)}" }
                failed = true
            }
        }
        // A reservation can survive partial server claims, a staged outbox or lost activation.
        // Only a previously reserved ID is retried here; no new directory-driven change.
        val memberships = try {
            membershipNative?.pendingMemberships(userId).orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS pending membership listing failed: ${safeMlsNativeStatus(error)}" }
            failed = true
            emptyList()
        }
        for (attempt in memberships) {
            if (owner.userId.value != userId) return
            if (attempt.ownerId != userId) throw MlsContentRejected()
            try {
                reconcileMembership(attempt.intent.conversationId, onlyPending = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w { "MLS pending membership delivery failed: ${safeMlsNativeStatus(error)}" }
                failed = true
            }
        }
        // Recipients may have persisted a Commit before losing the ACK response, even when
        // there is no sender outbox. Restore those receipts without touching ratchets.
        val rotationReceipts = try {
            epochNative?.unacknowledgedRotations(userId).orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS rotation receipt listing failed: ${safeMlsNativeStatus(error)}" }
            failed = true
            emptyList()
        }
        val membershipReceipts = try {
            membershipNative?.unacknowledgedMemberships(userId).orEmpty()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS membership receipt listing failed: ${safeMlsNativeStatus(error)}" }
            failed = true
            emptyList()
        }
        for (conversationId in (rotationReceipts + membershipReceipts)
            .map(MlsRotationReceipt::conversationId).distinct()) {
            if (owner.userId.value != userId) return
            try {
                lockFor(userId, conversationId).withLock {
                    if (native.hasLocalGroup(userId, conversationId)) synchronize(userId, conversationId)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                log.w { "MLS pending receipt replay failed: ${safeMlsNativeStatus(error)}" }
                failed = true
            }
        }
        if (owner.userId.value != userId) return
        if (failed) throw MlsContentRejected()
    }

    private suspend fun synchronize(userId: String, conversationId: String,
        stopAfter: MlsReceiveCursor? = null) {
        var cursor = try {
            native.receiveCursor(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            log.w { "MLS native receive cursor unavailable: ${safeMlsNativeStatus(error)}" }
            throw MlsContentRejected()
        }
        if (cursor != null && (cursor.deliveryOrder <= 0 || cursor.messageId.isBlank())) {
            throw MlsServerOrderRejected()
        }
        // A cursor stores an order and ID, not an event type. If it already matches the hint,
        // require the exact durable native Commit receipt BEFORE retrying its server ACK;
        // an application cursor with the same server-claimed ID is not Commit proof.
        if (stopAfter != null && cursor == stopAfter) {
            val receipt = MlsRotationReceipt(conversationId, stopAfter.messageId)
            if (epochNative?.unacknowledgedRotations(userId)?.contains(receipt) != true &&
                membershipNative?.unacknowledgedMemberships(userId)?.contains(receipt) != true
            ) throw MlsContentRejected()
        }
        // A routing hint never proves an already-advanced native cursor included this exact
        // Commit. Never ACK it just because a later application wire was opened.
        if (stopAfter != null && cursor != null && cursor.deliveryOrder >= stopAfter.deliveryOrder &&
            cursor != stopAfter) throw MlsServerOrderRejected()
        val device = if (epochRemote != null) {
            installationId?.invoke()?.takeIf { it.isNotBlank() } ?: throw MlsServerOrderRejected()
        } else null
        if (device != null) {
            retryRotationReceipts(userId, conversationId, device)
            retryMembershipReceipts(userId, conversationId, device)
        }
        // A lost ACK after the exact native transition can retry without consuming later
        // application wires or another pending Commit in this closed-chat inbox pass.
        if (stopAfter != null && cursor == stopAfter) return
        while (owner.userId.value == userId) {
            val batch = if (epochRemote != null) {
                epochRemote.eventsAfter(conversationId, device ?: throw MlsServerOrderRejected(),
                    cursor?.deliveryOrder, PAGE_SIZE)
            } else {
                // Synthetic tests of epoch-1 native history use their older fake application
                // feed. Product DI always provides the Commit-aware transport and installation.
                remote.fetchAfter(conversationId, cursor?.deliveryOrder, PAGE_SIZE).map { row ->
                    MlsEpochEventDto("application", row.deliveryOrder, applicationMessage = row)
                }
            }
            if (batch.size > PAGE_SIZE) throw MlsServerOrderRejected()
            for (event in batch) {
                if (owner.userId.value != userId) return
                // The closed-chat hint may refer to a Commit followed by more events in this
                // very batch. Stop at that exact authenticated native cursor, never a later
                // event or a different server-supplied ID at the same order.
                if (stopAfter != null && event.deliveryOrder >= stopAfter.deliveryOrder &&
                    (event.deliveryOrder != stopAfter.deliveryOrder ||
                        event.eventType != "commit" ||
                        event.epochCommit?.commitId != stopAfter.messageId)
                ) throw MlsServerOrderRejected()
                if (event.eventType == "commit") {
                    val row = event.epochCommit ?: throw MlsServerOrderRejected()
                    val next = MlsReceiveCursor(event.deliveryOrder, row.commitId)
                    if (event.applicationMessage != null || row.conversationId != conversationId ||
                        row.deliveryOrder != event.deliveryOrder || row.commitId.isBlank() ||
                        row.fromEpoch <= 0 || row.fromEpoch == Long.MAX_VALUE ||
                        row.toEpoch != row.fromEpoch + 1 ||
                        row.wireVersion != 1 || row.commitWire.isBlank() ||
                        (cursor != null && !after(next, cursor))
                    ) throw MlsServerOrderRejected()
                    // SQL has no MLS signing key or ratchet. Only the native transition can
                    // authenticate this previous-epoch Commit and commit its shared cursor.
                    val recipient = device ?: throw MlsContentRejected()
                    val changed = row.fromRoster != row.toRoster ||
                        row.fromMembershipRevision != row.toMembershipRevision
                    val applied = try {
                        if (changed) {
                            membershipNative?.applyMembership(userId, row) ?: false
                        } else {
                            epochNative?.applyRotation(userId, row) ?: false
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        throw MlsContentRejected()
                    }
                    if (!applied || native.receiveCursor(userId, conversationId) != next) {
                        throw MlsContentRejected()
                    }
                    cursor = next
                    val receipt = MlsRotationReceipt(conversationId, row.commitId)
                    if (changed) retryMembershipReceipts(userId, conversationId, recipient, receipt)
                    else retryRotationReceipts(userId, conversationId, recipient, receipt)
                    if (cursor == stopAfter) return
                    continue
                }
                if (event.eventType != "application") throw MlsContentRejected()
                val row = event.applicationMessage ?: throw MlsServerOrderRejected()
                if (event.epochCommit != null || event.deliveryOrder != row.deliveryOrder) {
                    throw MlsServerOrderRejected()
                }
                val next = MlsReceiveCursor(row.deliveryOrder, row.id)
                if (row.conversationId != conversationId || row.id.isBlank() ||
                    row.clientId.isBlank() || row.wireVersion != 1 || row.deliveryOrder <= 0 ||
                    (cursor != null && !after(next, cursor))
                ) throw MlsServerOrderRejected()
                val staged = try {
                    native.stage(userId, row)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    log.w { "MLS native receive stage rejected: ${safeMlsNativeStatus(error)}" }
                    throw MlsContentRejected()
                }
                try {
                    validate(staged, row, conversationId)
                } catch (_: MlsContentRejected) {
                    log.w { "MLS staged application context rejected" }
                    throw MlsContentRejected()
                }
                val completed = try {
                    native.complete(userId, row)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    log.w { "MLS native receive completion rejected: ${safeMlsNativeStatus(error)}" }
                    throw MlsContentRejected()
                }
                try {
                    validate(completed, row, conversationId)
                } catch (_: MlsContentRejected) {
                    log.w { "MLS completed application context rejected" }
                    throw MlsContentRejected()
                }
                if (!staged.content.contentEquals(completed.content)) throw MlsContentRejected()
                cursor = next
            }
            if (batch.size < PAGE_SIZE) return
            // An offline backlog may contain many pages. Continue without storing plaintext in
            // Room or holding the UI thread; the native cursor is committed one row at a time.
            yield()
        }
    }

    /** Cursor advancement and SQL receipt are separate. A timeout after the relay ACK leaves
     * the native inbox pending; the next sync retries the same idempotent RPC, never a new wire. */
    private suspend fun retryRotationReceipts(
        userId: String, conversationId: String, deviceId: String,
        required: MlsRotationReceipt? = null,
    ) {
        val epoch = epochNative ?: if (required == null) return else throw MlsContentRejected()
        val remote = epochRemote ?: throw MlsContentRejected()
        val pending = epoch.unacknowledgedRotations(userId)
        if (required != null && required !in pending) throw MlsContentRejected()
        for (receipt in pending) {
            if (receipt.conversationId != conversationId) continue
            if (owner.userId.value != userId || receipt.commitId.isBlank()) throw MlsContentRejected()
            if (!remote.acknowledgeCommit(conversationId, receipt.commitId, deviceId)) {
                throw MlsContentRejected()
            }
            if (owner.userId.value != userId) throw MlsContentRejected()
            epoch.markRotationAcknowledged(userId, receipt)
        }
    }

    private suspend fun retryMembershipReceipts(
        userId: String, conversationId: String, deviceId: String,
        required: MlsRotationReceipt? = null,
    ) {
        val membership = membershipNative ?: if (required == null) return else throw MlsContentRejected()
        val transport = epochRemote ?: throw MlsContentRejected()
        val pending = membership.unacknowledgedMemberships(userId)
        if (required != null && required !in pending) throw MlsContentRejected()
        for (receipt in pending) {
            if (receipt.conversationId != conversationId) continue
            if (owner.userId.value != userId || receipt.commitId.isBlank()) throw MlsContentRejected()
            if (!transport.acknowledgeCommit(conversationId, receipt.commitId, deviceId)) {
                throw MlsContentRejected()
            }
            if (owner.userId.value != userId) throw MlsContentRejected()
            membership.markMembershipAcknowledged(userId, receipt)
        }
    }

    /** Fill a VISIBLE page from completed SQLCipher history. Title events from a sender who was
     * not an administrator still occupy ordered native rows, but cannot consume every slot in
     * the timeline or hide older messages. The cursor always advances over the last inspected
     * native row; an early stop inside a batch must not skip the remaining rows. */
    private suspend fun visibleHistoryPage(
        userId: String, conversationId: String, before: MlsHistoryCursor?, wanted: Int,
    ): VisibleHistoryPage {
        require(wanted in 1..MAX_WINDOW)
        val items = ArrayList<Message>(wanted)
        var cursor = before
        while (items.size < wanted) {
            if (owner.userId.value != userId) throw CancellationException("MLS history owner changed")
            val rows = native.history(userId, conversationId, cursor, PAGE_SIZE)
            if (rows.size > PAGE_SIZE) throw MlsContentRejected()
            for ((index, row) in rows.withIndex()) {
                val position = MlsHistoryCursor(row.createdAt, row.messageId)
                if (cursor != null && (position.createdAt > cursor.createdAt ||
                    position.createdAt == cursor.createdAt && position.messageId >= cursor.messageId)
                ) throw MlsContentRejected()
                val message = row.toVisibleMessage(conversationId)
                cursor = position
                if (message != null && message.content !is MessageContent.Reaction &&
                    message.content !is MessageContent.Edit &&
                    message.content !is MessageContent.Retraction &&
                    message.content !is MessageContent.PollVote) items += message
                if (items.size == wanted) {
                    return VisibleHistoryPage(items, cursor, index < rows.lastIndex || rows.size == PAGE_SIZE)
                }
            }
            if (rows.size < PAGE_SIZE) return VisibleHistoryPage(items, cursor, hasOlder = false)
            // Large native histories (including suppressed events) must remain cancellable.
            yield()
        }
        return VisibleHistoryPage(items, cursor, hasOlder = false)
    }

    @Serializable
    private data class VisibleHistoryPage(
        val items: List<Message>, val oldestNative: MlsHistoryCursor?, val hasOlder: Boolean,
    )

    /** Archive recovery is independent of group membership. It cannot supply a native signer,
     * mark a message read, or turn a pre-join ciphertext into an MLS application send. */
    private suspend fun refreshRecoveredView(userId: String, conversationId: String) {
        val recovered = archive?.recover(conversationId)
        if (recovered.isNullOrEmpty()) {
            clearRecoveredView(userId, conversationId)
            return
        }
        val projected = MlsMessageMutationProjection.fromArchive(userId, conversationId, recovered)
            .map { it.copy(isRecoveredArchive = true) }
        // Never page the UNAUTHENTICATED relay: recover() has opened and checked every sealed
        // record and the complete manifest before even the first visible page is selected.
        if (owner.userId.value != userId) throw MlsHistoryArchiveRejected()
        lockFor(userId, conversationId).withLock {
            if (owner.userId.value != userId) return@withLock
            // Serialize this exact native hide check with hideForMe. A hide committed while the
            // remote archive was opening must not be overwritten by a stale projected view.
            val view = locallyVisibleRecovered(userId, conversationId, projected)
            val key = key(userId, conversationId)
            if (view.isEmpty()) {
                recoveredViews.update { it - key }
                windows.update { current ->
                    val previous = current[key] ?: return@update current
                    current + (key to previous.copy(
                        items = previous.items.filterNot { it.isRecoveredArchive },
                        recoveredCount = 0, hasOlderRecovered = false,
                    ))
                }
                return@withLock
            }
            recoveredViews.update { it + (key to view) }
            windows.update { current ->
                val previous = current[key]
                val count = (previous?.recoveredCount?.coerceAtLeast(PAGE_SIZE) ?: PAGE_SIZE)
                    .coerceAtMost(view.size)
                val items = mergeRecovered(previous?.items.orEmpty().filterNot { it.isRecoveredArchive },
                    view.take(count))
                current + (key to Window(items, previous?.hasOlderNative ?: false,
                    previous?.oldestNative, count, count < view.size))
            }
        }
    }

    private suspend fun clearRecoveredView(userId: String, conversationId: String) {
        if (owner.userId.value != userId) return
        lockFor(userId, conversationId).withLock {
            if (owner.userId.value != userId) return@withLock
            val key = key(userId, conversationId)
            recoveredViews.update { it - key }
            windows.update { current ->
                val window = current[key] ?: return@update current
                current + (key to window.copy(
                    items = window.items.filterNot { it.isRecoveredArchive },
                    recoveredCount = 0, hasOlderRecovered = false,
                ))
            }
        }
    }

    /** A restored archive may predate a local hide. The signed-in native store knows that
     * device's hidden rows, including after a restart. A native lookup failure stops this view;
     * a missing local group has no old hide state and cannot replace a server-side tombstone.
     * Fresh installations still need durable cross-device archive deletion. */
    private suspend fun locallyVisibleRecovered(
        userId: String, conversationId: String, recovered: List<Message>,
    ): List<Message> {
        if (!native.hasLocalGroup(userId, conversationId)) return recovered
        val visible = ArrayList<Message>(recovered.size)
        for (message in recovered) {
            if (owner.userId.value != userId) throw CancellationException("MLS history owner changed")
            val local = native.authenticatedRecord(userId, conversationId, message.id.value)
            if (local?.isHidden != true) visible += message
        }
        if (owner.userId.value != userId) throw CancellationException("MLS history owner changed")
        return visible
    }

    private fun mergeRecovered(nativeItems: List<Message>, recovered: List<Message>): List<Message> {
        val nativeIds = nativeItems.map { it.id }.toSet()
        return (nativeItems + recovered.filterNot { it.id in nativeIds })
            .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
    }

    private suspend fun refresh(userId: String, conversationId: String) {
        val key = key(userId, conversationId)
        val previous = windows.value[key]
        val limit = ((previous?.items?.count { !it.isRecoveredArchive } ?: 0) + PAGE_SIZE)
            .coerceIn(PAGE_SIZE, MAX_WINDOW)
        val page = visibleHistoryPage(userId, conversationId, before = null, wanted = limit)
        if (owner.userId.value != userId) return
        // Reload the entire prior visible window plus one page. Never union an old in-memory
        // item: another owner-bound view may have hidden it since the last sync.
        val base = page.items.distinctBy { it.id }
            .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
            .take(MAX_WINDOW)
        val nativeItems = MlsMessageMutationProjection.apply(native, owner, userId, conversationId, base)
        if (owner.userId.value != userId) return
        val recovered = recoveredViews.value[key].orEmpty()
        val count = previous?.recoveredCount?.coerceAtMost(recovered.size) ?: 0
        val items = mergeRecovered(nativeItems, recovered.take(count))
        windows.update { it + (key to Window(items, page.hasOlder, page.oldestNative,
            count, count < recovered.size)) }
    }

    private fun validate(opened: MlsOpenedApplicationMessage, row: MlsApplicationMessageDto, conversationId: String) {
        if (opened.messageId != row.id || opened.conversationId != conversationId ||
            opened.clientId != row.clientId || opened.senderId != row.senderId ||
            opened.senderDeviceId != row.senderDeviceId || opened.groupId != row.groupId ||
            opened.epoch != row.epoch || opened.createdAt != row.createdAt ||
            opened.deliveryOrder != row.deliveryOrder ||
            opened.senderWasGroupAdmin != row.senderWasGroupAdmin || row.roster.isEmpty()
        ) throw MlsContentRejected()
        // Suppress an unauthorized *title* only AFTER validating the exact MLS inner content.
        // Its valid sender ratchet still needs to advance so later messages can be received.
        opened.toVisibleMessage(conversationId)
    }

    /** Historical role is the SQL snapshot bound to this exact native ACK, never today's role. */
    private suspend fun metadataAckError(
        userId: String, conversationId: String, clientId: String, messageId: String,
        expected: MessageContent,
    ): MessageError? {
        val acknowledged = try {
            native.authenticatedRecord(userId, conversationId, messageId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MessageError.ConfirmationUnknown
        }
        if (owner.userId.value != userId) return MessageError.SessionExpired
        if (acknowledged == null || acknowledged.messageId != messageId ||
            acknowledged.conversationId != conversationId ||
            acknowledged.senderId != userId || acknowledged.clientId != clientId
        ) return MessageError.ConfirmationUnknown
        if (!acknowledged.senderWasGroupAdmin) return MessageError.ActionNotAllowed
        val exactMetadata = try {
            acknowledged.toMessage(conversationId).content == expected
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        return if (exactMetadata && owner.userId.value == userId) null else MessageError.ConfirmationUnknown
    }

    /** Relay-frozen time can cross an edit/delete window after local preflight. Never claim a
     * delivered-but-ineligible event changed the target; recipients use the same policy. */
    private suspend fun mutationAckError(
        userId: String, conversationId: String, clientId: String, messageId: String,
        expected: MessageContent,
    ): MessageError? {
        val targetId = when (expected) {
            is MessageContent.Edit -> expected.targetMessageId
            is MessageContent.Retraction -> expected.targetMessageId
            is MessageContent.PollVote -> expected.targetMessageId
            else -> return MessageError.ConfirmationUnknown
        }
        val eventRecord = try {
            native.authenticatedRecord(userId, conversationId, messageId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MessageError.ConfirmationUnknown
        } ?: return MessageError.ConfirmationUnknown
        val event = eventRecord.toVisibleMessage(conversationId)
            ?: return MessageError.ConfirmationUnknown
        if (owner.userId.value != userId) return MessageError.SessionExpired
        if (event.id.value != messageId || event.clientId.value != clientId ||
            event.senderId.value != userId || event.content != expected
        ) return MessageError.ConfirmationUnknown
        val targetRecord = try {
            native.authenticatedRecord(userId, conversationId, targetId.value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MessageError.ConfirmationUnknown
        } ?: return MessageError.ConfirmationUnknown
        val target = targetRecord.toVisibleMessage(conversationId)
            ?: return MessageError.ConfirmationUnknown
        if (owner.userId.value != userId) return MessageError.SessionExpired
        if (target.id != targetId) return MessageError.ActionNotAllowed
        val targetPrecedesEvent = if (eventRecord.deliveryOrder != null && targetRecord.deliveryOrder != null) {
            eventRecord.deliveryOrder > targetRecord.deliveryOrder
        } else {
            // Only a historical v12 sender ACK without an exact order uses the old comparison.
            target.sentAt < event.sentAt || target.sentAt == event.sentAt && target.id.value < event.id.value
        }
        if (!targetPrecedesEvent) return MessageError.ActionNotAllowed
        val authorized = when (expected) {
            is MessageContent.Edit -> MessageActionPolicy.canEdit(target, UserId(userId), event.sentAt) &&
                target.sentAt - event.sentAt < MessageActionPolicy.EDIT_WINDOW &&
                (expected.newText != null || target.content !is MessageContent.Text)
            is MessageContent.Retraction -> MessageActionPolicy.canDeleteForEveryone(
                target, UserId(userId), event.sentAt) &&
                target.sentAt - event.sentAt < MessageActionPolicy.DELETE_FOR_EVERYONE_WINDOW
            is MessageContent.PollVote -> {
                // The original row remains a poll after a retraction. Do not report a vote as
                // applied if completed native history already shows the target was withdrawn.
                val visible = try {
                    MlsMessageMutationProjection.apply(native, owner, userId,
                        conversationId, listOf(target)).single()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    return MessageError.ConfirmationUnknown
                }
                (visible.content as? MessageContent.Poll)?.poll?.let { poll ->
                    MlsPollContent.canonicalChoices(poll, expected.optionIds) == expected.optionIds
                } == true
            }
            else -> false
        }
        return if (authorized) null else MessageError.ActionNotAllowed
    }

    private fun sameAttempt(
        attempt: MlsProtectedAttempt, userId: String, conversationId: String, clientId: String,
        groupId: String, epoch: Long, revision: Int,
    ): Boolean = attempt.ownerId == userId && attempt.prepared.conversationId == conversationId &&
        attempt.prepared.clientId == clientId && attempt.prepared.groupId == groupId &&
        attempt.prepared.epoch == epoch && attempt.prepared.membershipRevision == revision &&
        attempt.prepared.wireVersion == 1 && attempt.prepared.wire.isNotBlank() &&
        attempt.prepared.roster.isNotEmpty()

    private fun after(next: MlsReceiveCursor, old: MlsReceiveCursor): Boolean =
        next.deliveryOrder > old.deliveryOrder

    private suspend fun lockFor(userId: String, conversationId: String): Mutex = locksGuard.withLock {
        locks.getOrPut(key(userId, conversationId)) { Mutex() }
    }

    private fun key(userId: String, conversationId: String): String = "$userId/$conversationId"

    private companion object {
        const val PAGE_SIZE = 100
        const val MAX_WINDOW = 500
        const val SEARCH_PAGE_SIZE = 30
        const val MAX_SEARCH_SCAN = 500
        /** A push is timely; do not scan unbounded native history just to improve its wording. */
        const val MAX_PUSH_SILENT_LOOKAHEAD = 16
    }
}
