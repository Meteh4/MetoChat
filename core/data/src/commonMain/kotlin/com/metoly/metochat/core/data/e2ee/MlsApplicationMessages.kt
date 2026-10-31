@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.validation.MessageValidator
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.message.ClientMessageId
import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.model.message.MessageId
import com.metoly.metochat.core.model.message.MessageTimeline
import com.metoly.metochat.core.model.message.SealedContent
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.e2ee.MlsApplicationMessageDto
import com.metoly.metochat.core.network.e2ee.MlsApplicationRemoteDataSource
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable

@Serializable
internal sealed interface MlsTextSendOutcome {
    @Serializable data class Confirmed(val messageId: String) : MlsTextSendOutcome
    @Serializable data class Failed(val reason: MessageError) : MlsTextSendOutcome
}

private class MlsContentRejected : Exception("MLS content could not be authenticated")
private class MlsServerOrderRejected : Exception("MLS feed cursor moved backwards or repeated")

/**
 * App-facing text send, offline catch-up and timeline over a native transactional MLS store.
 * No MLS plaintext goes into Room's message table or its legacy JSON outbox. The UI sees
 * only native-authenticated content from protected history; a bad ciphertext stops the ordered
 * feed without advancing the cursor, rather than skipping the message or trying a legacy RPC.
 *
 * This component is connected to [com.metoly.metochat.core.data.message.OfflineFirstMessageRepository]
 * when a real [MlsNativeApplicationStore] is installed. The Rust feasibility tool is NOT that
 * implementation: it has no app key lifecycle, platform bridge or safe identity enrollment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class MlsApplicationMessages(
    private val native: MlsNativeApplicationStore,
    private val remote: MlsApplicationRemoteDataSource,
    private val delivery: MlsApplicationDelivery,
    private val owner: LocalDataOwner,
    applicationScope: CoroutineScope,
    private val verifiedForSend: suspend (ownerId: String, conversationId: String) -> Boolean,
) {
    @Serializable
    private data class Window(val items: List<Message>, val hasOlder: Boolean)
    private val windows = MutableStateFlow<Map<String, Window>>(emptyMap())
    private val locksGuard = Mutex()
    private val locks = mutableMapOf<String, Mutex>()

    init {
        applicationScope.launch {
            owner.userId.collect { userId ->
                // Account switching must not retain decrypted content from the previous owner.
                windows.update { current ->
                    if (userId == null) emptyMap() else current.filterKeys { it.startsWith("$userId/") }
                }
                locksGuard.withLock { locks.keys.retainAll { it.startsWith("$userId/") } }
            }
        }
    }

    suspend fun hasLocalGroup(conversationId: String): Boolean {
        val userId = owner.userId.value ?: return false
        return try {
            native.hasLocalGroup(userId, conversationId) && owner.userId.value == userId
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }

    /** No untrusted server field is displayed as message content. Only text is enabled until
     * encrypted file/key handling and MLS poll ballots have their own native receive paths. */
    suspend fun sendText(conversationId: String, clientId: String, text: String): MlsTextSendOutcome {
        val userId = owner.userId.value ?: return MlsTextSendOutcome.Failed(MessageError.SessionExpired)
        if (conversationId.isBlank() || clientId.isBlank()) {
            return MlsTextSendOutcome.Failed(MessageError.EncryptionFailed)
        }
        val normalized = MessageValidator.normalize(text)
        MessageValidator.validate(normalized)?.let { return MlsTextSendOutcome.Failed(it) }
        val content = SealedContent.encode(
            MessageContent.Text(normalized), SealedContent.Context(conversationId, clientId),
        )
        return lockFor(userId, conversationId).withLock {
            if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
            val existing = try {
                native.preparedForContent(userId, conversationId, clientId, content)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withLock MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
            }
            if (existing == null) {
                // The old verify-before-send policy is not a UI decoration. An initial Welcome
                // or a server directory result cannot authorize a new native ratchet step.
                val verified = try {
                    verifiedForSend(userId, conversationId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                if (owner.userId.value != userId) return@withLock MlsTextSendOutcome.Failed(MessageError.SessionExpired)
                if (!verified) return@withLock MlsTextSendOutcome.Failed(MessageError.VerificationRequired)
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
                MlsDeliveryOutcome.NoPreparedWire, MlsDeliveryOutcome.ConfirmationUnknown ->
                    MlsTextSendOutcome.Failed(MessageError.ConfirmationUnknown)
            }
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
        launch {
            windows.map { it[key] }.filterNotNull().distinctUntilChanged().collect { window ->
                if (owner.userId.value == userId) send(AppResult.Success(
                    MessageTimeline(UserId(userId), window.items, hasOlderMessages = window.hasOlder, isLoaded = true),
                ))
            }
        }
        try {
            lockFor(userId, conversationId.value).withLock { refresh(userId, conversationId.value) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            send(AppResult.Failure(MessageError.DecryptionFailed))
        }
        combine(changes.onStart { emit(Unit) }, isOnline) { _, online -> online }.collect { online ->
            if (!online || owner.userId.value != userId) return@collect
            try {
                lockFor(userId, conversationId.value).withLock {
                    synchronize(userId, conversationId.value)
                    refresh(userId, conversationId.value)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MlsContentRejected) {
                send(AppResult.Failure(MessageError.DecryptionFailed))
            } catch (_: MlsServerOrderRejected) {
                send(AppResult.Failure(MessageError.DecryptionFailed))
            } catch (_: Exception) {
                send(AppResult.Failure(MessageError.Network))
            }
        }
    }

    suspend fun loadOlder(conversationId: String): AppResult<Unit, MessageError> {
        val userId = owner.userId.value ?: return AppResult.Failure(MessageError.SessionExpired)
        return try {
            lockFor(userId, conversationId).withLock {
                val key = key(userId, conversationId)
                val window = windows.value[key]
                if (window == null) {
                    refresh(userId, conversationId)
                } else if (window.hasOlder) {
                    val oldest = window.items.lastOrNull() ?: throw MlsContentRejected()
                    val rows = native.history(
                        userId, conversationId, MlsHistoryCursor(oldest.sentAt, oldest.id.value), PAGE_SIZE,
                    )
                    val older = rows.map { it.toMessage(conversationId) }
                    if (owner.userId.value != userId) return@withLock AppResult.Failure(MessageError.SessionExpired)
                    val items = (window.items + older).distinctBy { it.id }
                        .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
                    windows.update { it + (key to Window(items, rows.size == PAGE_SIZE)) }
                }
                AppResult.Success(Unit)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppResult.Failure(MessageError.DecryptionFailed)
        }
    }

    /** Resume native committed attempts, never a Room draft. A failure leaves the exact wire in
     * SQLCipher for another retry; it does not synthesize a new application message. */
    suspend fun resumePending() {
        val userId = owner.userId.value ?: return
        val attempts = native.pending(userId)
        for (attempt in attempts) {
            if (owner.userId.value != userId) return
            if (attempt.ownerId != userId || attempt.prepared.clientId.isBlank()) return
            val conversationId = attempt.prepared.conversationId
            lockFor(userId, conversationId).withLock {
                if (delivery.sendCommitted(attempt.prepared.clientId) is MlsDeliveryOutcome.Confirmed) {
                    refresh(userId, conversationId)
                }
            }
        }
    }

    private suspend fun synchronize(userId: String, conversationId: String) {
        var cursor = native.receiveCursor(userId, conversationId)
        if (cursor != null && (cursor.deliveryOrder <= 0 || cursor.messageId.isBlank())) {
            throw MlsServerOrderRejected()
        }
        while (owner.userId.value == userId) {
            val batch = remote.fetchAfter(conversationId, cursor?.deliveryOrder, PAGE_SIZE)
            if (batch.size > PAGE_SIZE) throw MlsServerOrderRejected()
            for (row in batch) {
                if (owner.userId.value != userId) return
                val next = MlsReceiveCursor(row.deliveryOrder, row.id)
                if (row.conversationId != conversationId || row.id.isBlank() ||
                    row.clientId.isBlank() || row.wireVersion != 1 || row.deliveryOrder <= 0 ||
                    (cursor != null && !after(next, cursor))
                ) throw MlsServerOrderRejected()
                val staged = try {
                    native.stage(userId, row)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    throw MlsContentRejected()
                }
                validate(staged, row, conversationId)
                val completed = try {
                    native.complete(userId, row)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    throw MlsContentRejected()
                }
                validate(completed, row, conversationId)
                if (!staged.content.contentEquals(completed.content)) throw MlsContentRejected()
                cursor = next
            }
            if (batch.size < PAGE_SIZE) return
            // An offline backlog may contain many pages. Continue without storing plaintext in
            // Room or holding the UI thread; the native cursor is committed one row at a time.
            yield()
        }
    }

    private suspend fun refresh(userId: String, conversationId: String) {
        val key = key(userId, conversationId)
        val previous = windows.value[key]
        val limit = ((previous?.items?.size ?: 0) + PAGE_SIZE).coerceIn(PAGE_SIZE, MAX_WINDOW)
        val recent = native.history(userId, conversationId, before = null, limit = limit)
            .map { it.toMessage(conversationId) }
        if (owner.userId.value != userId) return
        val items = (recent + previous?.items.orEmpty()).distinctBy { it.id }
            .sortedWith(compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value })
            .take(MAX_WINDOW)
        windows.update { it + (key to Window(
            items, previous?.hasOlder == true || recent.size == limit || items.size == MAX_WINDOW,
        )) }
    }

    private fun MlsOpenedApplicationMessage.toMessage(expectedConversationId: String): Message {
        if (messageId.isBlank() || conversationId != expectedConversationId || clientId.isBlank() ||
            senderId.isBlank() || senderDeviceId.isBlank() || groupId.isBlank() || epoch <= 0
        ) throw MlsContentRejected()
        val opened = SealedContent.openMls(content, SealedContent.Context(conversationId, clientId))
        val text = (opened as? SealedContent.Opened.Content)?.content as? MessageContent.Text
            ?: throw MlsContentRejected()
        return Message(
            id = MessageId(messageId), clientId = ClientMessageId(clientId),
            conversationId = ConversationId(conversationId), senderId = UserId(senderId),
            content = text, sentAt = createdAt,
        )
    }

    private fun validate(opened: MlsOpenedApplicationMessage, row: MlsApplicationMessageDto, conversationId: String) {
        if (opened.messageId != row.id || opened.conversationId != conversationId ||
            opened.clientId != row.clientId || opened.senderId != row.senderId ||
            opened.senderDeviceId != row.senderDeviceId || opened.groupId != row.groupId ||
            opened.epoch != row.epoch || opened.createdAt != row.createdAt || row.roster.isEmpty()
        ) throw MlsContentRejected()
        opened.toMessage(conversationId)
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
    }
}
