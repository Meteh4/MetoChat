@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.common.RemoteErrorCodes
import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import com.metoly.metochat.core.model.message.GroupMembershipEvent
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageError
import com.metoly.metochat.core.network.e2ee.MlsConversationCreationRemoteDataSource
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Never report success until BOTH MLS activation and the exact encrypted title's native
 * acknowledgment. Waiting for other devices or a blocked signed-tree/live-relay send is NOT
 * a created, titled group. Its native intent remains recoverable after a process restart. */
@Serializable
internal sealed interface MlsNamedGroupOutcome {
    @Serializable data class Ready(val conversationId: String) : MlsNamedGroupOutcome
    @Serializable data class WaitingForOtherDevices(val conversationId: String) : MlsNamedGroupOutcome
    @Serializable data class VerificationRequired(val conversationId: String) : MlsNamedGroupOutcome
    @Serializable data class ConfirmationUnknown(val conversationId: String) : MlsNamedGroupOutcome
    @Serializable data object Unavailable : MlsNamedGroupOutcome
    @Serializable data object RemoteUnavailable : MlsNamedGroupOutcome
    @Serializable data object PeerUnavailable : MlsNamedGroupOutcome
    @Serializable data object UntrustedDirectory : MlsNamedGroupOutcome
    @Serializable data object PermissionDenied : MlsNamedGroupOutcome
    @Serializable data object Conflict : MlsNamedGroupOutcome
    @Serializable data object InvalidRequest : MlsNamedGroupOutcome
    @Serializable data object SessionChanged : MlsNamedGroupOutcome
}

/** Each independent group has its own owner-bound title, UUID, Welcome and application outbox.
 * The RPC receives only member UUIDs and retries each previously reserved group UUID. Native
 * SQLCipher is the durable authority; the process mutex serializes UI and foreground replay. */
internal enum class MlsNamedGroupReplay { Complete, Incomplete, SessionChanged }

internal class MlsNamedGroupCreation(
    private val creation: MlsConversationCreationRemoteDataSource,
    private val native: MlsNativeSessionStore?,
    private val creator: MlsInitialGroupCreator?,
    private val activation: MlsInitialActivation?,
    private val intents: MlsBootstrapIntentStore,
    private val owner: LocalDataOwner,
    private val identity: DeviceIdentity,
    private val ioDispatcher: CoroutineDispatcher,
    private val isCurrentAdmin: suspend (String, String) -> Boolean,
    private val confirmTitle: suspend (MlsGroupTitleIntent, String) -> MlsTitleReadbackOutcome,
    private val sendTitle: suspend (MlsGroupTitleIntent, String) -> MlsTextSendOutcome,
) {
    private val mutex = Mutex()

    suspend fun create(title: String, members: List<String>): MlsNamedGroupOutcome = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsNamedGroupOutcome.SessionChanged
        val normalized = normalizedMlsGroupTitle(title)
            ?: return@withLock MlsNamedGroupOutcome.InvalidRequest
        if (members.isEmpty() || members.size > 99 || members.any { it == userId } ||
            members.distinct().size != members.size || members.any { !canonicalUuid(it) }
        ) return@withLock MlsNamedGroupOutcome.InvalidRequest
        val deviceId = enrolledDevice(userId) ?: return@withLock MlsNamedGroupOutcome.Unavailable
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val titleStore = native as? MlsNativeGroupTitleStore
            ?: return@withLock MlsNamedGroupOutcome.Unavailable
        val sortedMembers = members.sorted()
        val existing = try {
            titleStore.pendingGroupTitles(userId).singleOrNull { pending ->
                pending.title == normalized && pending.memberIds == sortedMembers
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupOutcome.Unavailable
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val intent = try {
            titleStore.reserveGroupTitle(userId, Uuid.random().toString(), Uuid.random().toString(),
                members, normalized)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Unknown native commit: the next call MUST read the same reservation, never guess
            // a fresh group ID or send a title through the plaintext group API.
            return@withLock MlsNamedGroupOutcome.Unavailable
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        if ((existing != null && intent != existing) || intent.title != normalized ||
            intent.memberIds != sortedMembers) return@withLock MlsNamedGroupOutcome.Conflict
        continueIntent(userId, deviceId, titleStore, intent)
    }

    /** Resume a UI draft by its FIRST native-reserved ID, even if the foreground worker already
     * finished its title in the meantime. Never call reserveGroupTitle here: a repeat tap must
     * not create a duplicate group or send the picked photo to a different conversation. */
    suspend fun resume(
        conversationId: String, title: String, members: List<String>,
    ): MlsNamedGroupOutcome = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsNamedGroupOutcome.SessionChanged
        val normalized = normalizedMlsGroupTitle(title)
        if (!canonicalUuid(conversationId) || normalized != title ||
            members.isEmpty() || members.size > 99 || members.any { it == userId } ||
            members.distinct().size != members.size || members.any { !canonicalUuid(it) }
        ) return@withLock MlsNamedGroupOutcome.InvalidRequest
        val store = native ?: return@withLock MlsNamedGroupOutcome.Unavailable
        val titleStore = store as? MlsNativeGroupTitleStore
            ?: return@withLock MlsNamedGroupOutcome.Unavailable
        val activate = activation ?: return@withLock MlsNamedGroupOutcome.Unavailable
        val deviceId = enrolledDevice(userId) ?: return@withLock MlsNamedGroupOutcome.Unavailable
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val pending = try {
            titleStore.pendingGroupTitles(userId).firstOrNull { it.conversationId == conversationId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupOutcome.Unavailable
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        if (pending != null) {
            if (pending.title != title || pending.memberIds != members.sorted()) {
                return@withLock MlsNamedGroupOutcome.Conflict
            }
            return@withLock continueIntent(userId, deviceId, titleStore, pending)
        }
        // The foreground retry may have consumed the native title intent, but only AFTER the
        // exact MLS admin ACK. Reopen the original Welcome, current active state and completed
        // native title. A Room row or the absence of a pending intent is NOT proof of success.
        val prepared = try {
            store.loadPrepared(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupOutcome.Unavailable
        } ?: return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        if (prepared.ownerId != userId || prepared.prepared.conversationId != conversationId ||
            prepared.prepared.senderDeviceId != deviceId ||
            prepared.prepared.roster.map { it.userId }.toSet() != members.toSet() + userId
        ) return@withLock MlsNamedGroupOutcome.Conflict
        when (activate.activate(conversationId, deviceId, repairNamedGroupRevision = true)) {
            is MlsInitialActivationOutcome.Enabled -> Unit
            MlsInitialActivationOutcome.SessionChanged -> return@withLock MlsNamedGroupOutcome.SessionChanged
            MlsInitialActivationOutcome.UntrustedDirectory ->
                return@withLock MlsNamedGroupOutcome.UntrustedDirectory
            MlsInitialActivationOutcome.PublicationConflict -> return@withLock MlsNamedGroupOutcome.Conflict
            else -> return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val titleEvent = try {
            if (!store.hasLocalGroup(userId, conversationId)) null
            else store.indexedGroupTitle(userId, conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val completedTitle = titleEvent ?: return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        val event = (completedTitle.toVisibleMessage(conversationId)?.content as? MessageContent.System)?.event
            ?: return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        if (completedTitle.senderId != userId || completedTitle.senderDeviceId != deviceId ||
            !completedTitle.senderWasGroupAdmin ||
            event.kind != GroupMembershipEvent.Kind.TitleChanged || event.newTitle != title
        ) return@withLock MlsNamedGroupOutcome.ConfirmationUnknown(conversationId)
        MlsNamedGroupOutcome.Ready(conversationId)
    }

    /** Foreground/reconnect retry, including if the first RPC committed and its response was
     * lost. A missing title store is not a reason to create a new conversation. */
    suspend fun resumePending(): MlsNamedGroupOutcome? = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsNamedGroupOutcome.SessionChanged
        val titleStore = native as? MlsNativeGroupTitleStore
            ?: return@withLock MlsNamedGroupOutcome.Unavailable
        val deviceId = enrolledDevice(userId) ?: return@withLock MlsNamedGroupOutcome.Unavailable
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        val intent = try {
            titleStore.pendingGroupTitles(userId).firstOrNull()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupOutcome.Unavailable
        } ?: return@withLock null
        if (owner.userId.value != userId) return@withLock MlsNamedGroupOutcome.SessionChanged
        continueIntent(userId, deviceId, titleStore, intent)
    }

    /** Foreground pass over EVERY private group-creation intent. One missing peer/verification
     * cannot strand another group's title. No result grants send permission or clears an intent:
     * only continueIntent's exact native ACK can mark an individual group ready. */
    suspend fun resumeAllPending(): MlsNamedGroupReplay = mutex.withLock {
        val userId = owner.userId.value ?: return@withLock MlsNamedGroupReplay.SessionChanged
        val titleStore = native as? MlsNativeGroupTitleStore
            ?: return@withLock MlsNamedGroupReplay.Incomplete
        val deviceId = enrolledDevice(userId) ?: return@withLock MlsNamedGroupReplay.Incomplete
        if (owner.userId.value != userId) return@withLock MlsNamedGroupReplay.SessionChanged
        val pending = try {
            titleStore.pendingGroupTitles(userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withLock MlsNamedGroupReplay.Incomplete
        }
        if (owner.userId.value != userId) return@withLock MlsNamedGroupReplay.SessionChanged
        var complete = true
        for (intent in pending) {
            if (owner.userId.value != userId) return@withLock MlsNamedGroupReplay.SessionChanged
            val outcome = try {
                continueIntent(userId, deviceId, titleStore, intent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsNamedGroupOutcome.Unavailable
            }
            if (owner.userId.value != userId || outcome == MlsNamedGroupOutcome.SessionChanged) {
                return@withLock MlsNamedGroupReplay.SessionChanged
            }
            if (outcome !is MlsNamedGroupOutcome.Ready) complete = false
        }
        if (complete) MlsNamedGroupReplay.Complete else MlsNamedGroupReplay.Incomplete
    }

    private suspend fun enrolledDevice(userId: String): String? {
        val store = native ?: return null
        val deviceId = try {
            withContext(ioDispatcher) { identity.deviceInfo().deviceId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        if (deviceId.isBlank() || owner.userId.value != userId) return null
        val enrolled = try {
            store.isEnrolled(userId, deviceId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        return deviceId.takeIf { enrolled && owner.userId.value == userId }
    }

    private suspend fun continueIntent(
        userId: String, deviceId: String, titleStore: MlsNativeGroupTitleStore,
        intent: MlsGroupTitleIntent,
    ): MlsNamedGroupOutcome {
        val store = native ?: return MlsNamedGroupOutcome.Unavailable
        val bootstrap = creator ?: return MlsNamedGroupOutcome.Unavailable
        val activate = activation ?: return MlsNamedGroupOutcome.Unavailable
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        // This call has NO title parameter. The server's conflict/owner/member checks also run
        // on a repeat, even if a reply was lost before native Welcome publication.
        val returned = try {
            creation.createNamedGroup(intent.conversationId, intent.memberIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            return when (val failure = error.toRemoteFailure()) {
                is RemoteFailure.Domain -> when (failure.code) {
                    RemoteErrorCodes.MLS_CONVERSATION_NOT_FOUND -> MlsNamedGroupOutcome.PeerUnavailable
                    "ML016" -> MlsNamedGroupOutcome.Conflict
                    "ML017" -> MlsNamedGroupOutcome.InvalidRequest
                    else -> MlsNamedGroupOutcome.Unavailable
                }
                RemoteFailure.SessionExpired -> MlsNamedGroupOutcome.SessionChanged
                RemoteFailure.Network, RemoteFailure.Unknown -> MlsNamedGroupOutcome.RemoteUnavailable
            }
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        if (returned != intent.conversationId) return MlsNamedGroupOutcome.Conflict
        val prepared = try {
            store.loadPrepared(userId, intent.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.Unavailable
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        if (prepared != null && (prepared.ownerId != userId ||
                prepared.prepared.conversationId != intent.conversationId ||
                prepared.prepared.senderDeviceId != deviceId ||
                prepared.prepared.roster.map { it.userId }.toSet() != intent.memberIds.toSet() + userId)
        ) return MlsNamedGroupOutcome.Conflict

        // A process may die AFTER activation and after the Room bootstrap intent was cleared,
        // but BEFORE the title was ACKed. Try activation first with the same prepared Welcome,
        // without reserving another bootstrap or claiming another set of KeyPackages.
        val alreadyEnabled = if (prepared == null) null else activate.activate(
            intent.conversationId, deviceId, repairNamedGroupRevision = true,
        )
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        val bootstrapId = if (alreadyEnabled is MlsInitialActivationOutcome.Enabled) {
            prepared!!.prepared.bootstrapId
        } else {
            when (alreadyEnabled) {
                MlsInitialActivationOutcome.SessionChanged -> return MlsNamedGroupOutcome.SessionChanged
                MlsInitialActivationOutcome.UntrustedDirectory -> return MlsNamedGroupOutcome.UntrustedDirectory
                MlsInitialActivationOutcome.PublicationConflict -> return MlsNamedGroupOutcome.Conflict
                else -> Unit
            }
            when (val started = bootstrap.start(intent.conversationId, deviceId,
                intent.memberIds.toSet())) {
                is MlsInitialGroupOutcome.Published -> {
                    when (activate.activate(intent.conversationId, deviceId,
                        repairNamedGroupRevision = true)) {
                        is MlsInitialActivationOutcome.Enabled -> started.bootstrapId
                        MlsInitialActivationOutcome.SessionChanged -> return MlsNamedGroupOutcome.SessionChanged
                        MlsInitialActivationOutcome.UntrustedDirectory -> return MlsNamedGroupOutcome.UntrustedDirectory
                        MlsInitialActivationOutcome.PublicationConflict -> return MlsNamedGroupOutcome.Conflict
                        else -> return MlsNamedGroupOutcome.WaitingForOtherDevices(intent.conversationId)
                    }
                }
                MlsInitialGroupOutcome.SessionChanged -> return MlsNamedGroupOutcome.SessionChanged
                MlsInitialGroupOutcome.UntrustedDirectory -> return MlsNamedGroupOutcome.UntrustedDirectory
                MlsInitialGroupOutcome.PublicationConflict -> return MlsNamedGroupOutcome.Conflict
                MlsInitialGroupOutcome.RetryExactWire, MlsInitialGroupOutcome.PackageUnavailable,
                MlsInitialGroupOutcome.RemoteUnavailable -> return MlsNamedGroupOutcome.RemoteUnavailable
                MlsInitialGroupOutcome.IncompleteRoster, MlsInitialGroupOutcome.NativeStoreUnavailable ->
                    return MlsNamedGroupOutcome.Unavailable
            }
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        // The native exact group must exist even when the server says enabled. A missing Room
        // bootstrap intent after activation is normal; never re-publish just to recreate it.
        val local = try {
            store.hasLocalGroup(userId, intent.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!local || owner.userId.value != userId) return MlsNamedGroupOutcome.Unavailable
        val outstanding = try {
            intents.pending(userId, deviceId).any { it.conversationId == intent.conversationId }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.Unavailable
        }
        if (outstanding) {
            val cleared = try {
                intents.complete(userId, intent.conversationId, deviceId, bootstrapId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (!cleared) return MlsNamedGroupOutcome.Unavailable
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        // A title that was already ACKed while this author was an administrator remains valid
        // after a later demotion. Native completion requires the exact sealed event and the
        // server's immutable send-time admin bit; it does NOT prepare or publish a new wire.
        val alreadyAcknowledged = try {
            titleStore.completeGroupTitle(userId, intent.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        if (alreadyAcknowledged) return MlsNamedGroupOutcome.Ready(intent.conversationId)
        // An ACK might have reached the relay immediately before the process died. Check ONLY
        // the exact native outbox and server row before today's role check: a demotion does not
        // invalidate a title legitimately sent while the author was an administrator.
        val readback = try {
            confirmTitle(intent, userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        when (readback) {
            is MlsTitleReadbackOutcome.Confirmed ->
                return completeConfirmedTitle(userId, titleStore, intent)
            is MlsTitleReadbackOutcome.Failed -> if (readback.reason != MessageError.ActionNotAllowed) {
                return when (readback.reason) {
                    MessageError.SessionExpired -> MlsNamedGroupOutcome.SessionChanged
                    MessageError.Network -> MlsNamedGroupOutcome.RemoteUnavailable
                    else -> MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
                }
            }
            MlsTitleReadbackOutcome.NotPrepared, MlsTitleReadbackOutcome.RetryExisting -> Unit
        }
        val historicallyRejected = readback == MlsTitleReadbackOutcome.Failed(MessageError.ActionNotAllowed)
        val admin = try {
            isCurrentAdmin(userId, intent.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.RemoteUnavailable
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        if (!admin) return MlsNamedGroupOutcome.PermissionDenied
        val titleToSend = if (historicallyRejected) {
            // Native reopens the exact old ACK and verifies its FALSE send-time role in the
            // same SQLCipher transaction that changes ONLY the pending intent's client ID.
            // No Kotlin/relay role claim is permitted to erase or authorize the old event.
            val replacementId = Uuid.random().toString()
            val renewed = try {
                titleStore.renewRejectedGroupTitle(userId, intent.conversationId,
                    intent.clientId, replacementId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
            }
            if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
            if (renewed.conversationId != intent.conversationId || renewed.clientId != replacementId ||
                renewed.memberIds != intent.memberIds || renewed.title != intent.title
            ) return MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
            renewed
        } else intent
        val result = try {
            sendTitle(titleToSend, userId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        return when (result) {
            is MlsTextSendOutcome.Confirmed -> completeConfirmedTitle(userId, titleStore, titleToSend)
            is MlsTextSendOutcome.Failed -> when (result.reason) {
                MessageError.VerificationRequired -> MlsNamedGroupOutcome.VerificationRequired(intent.conversationId)
                MessageError.ConfirmationUnknown -> MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
                MessageError.SessionExpired -> MlsNamedGroupOutcome.SessionChanged
                MessageError.ActionNotAllowed -> MlsNamedGroupOutcome.PermissionDenied
                MessageError.Network, MessageError.KeyChangedDuringSend -> MlsNamedGroupOutcome.RemoteUnavailable
                else -> MlsNamedGroupOutcome.Unavailable
            }
        }
    }

    private suspend fun completeConfirmedTitle(
        userId: String, titleStore: MlsNativeGroupTitleStore, intent: MlsGroupTitleIntent,
    ): MlsNamedGroupOutcome {
        val completed = try {
            titleStore.completeGroupTitle(userId, intent.conversationId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (owner.userId.value != userId) return MlsNamedGroupOutcome.SessionChanged
        return if (completed) MlsNamedGroupOutcome.Ready(intent.conversationId)
        else MlsNamedGroupOutcome.ConfirmationUnknown(intent.conversationId)
    }

    private fun canonicalUuid(value: String): Boolean =
        runCatching { Uuid.parse(value).toString() == value }.getOrDefault(false)
}
