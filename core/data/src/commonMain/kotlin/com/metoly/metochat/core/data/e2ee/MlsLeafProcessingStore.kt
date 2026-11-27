@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.database.entity.MetadataEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * What **this installation's own leaf** has done with one conversation's MLS group, per the facts a
 * client can actually know.
 *
 * The Delivery Service knows only that it accepted one group ciphertext at one epoch (ADR 0077); it has
 * no per-leaf delivery answer, and no client can reconstruct one afterwards. What *can* be reported is
 * local: the epoch this leaf durably joined at, the newest application-message epoch it opened, and how
 * many rows it refused.
 *
 * [joinedEpoch] is this leaf's own join, not the group's current epoch, and `0` when no join was ever
 * recorded — an unknown join must never be read as "joined at epoch 0", because that would silently
 * declare older messages reachable. [lastProcessedEpoch] advances only when native OpenMLS
 * authenticated and released a message for this leaf.
 */
internal data class MlsLeafConversationProcessing(
    val conversationId: String,
    val joinedEpoch: Long,
    val lastProcessedEpoch: Long?,
    val processedMessages: Int,
    val refusedMessages: Int,
)

/** The local leaf ledger of one account/device pair: one entry per conversation this leaf joined. */
internal data class MlsLeafProcessingRecord(
    val deviceId: String,
    val conversations: List<MlsLeafConversationProcessing>,
    // A full bounded ledger may already have evicted entries. This is not a completeness proof
    // when false: earlier failed writes and cross-instance races can still lose observations.
    val mayBeTruncated: Boolean = false,
) {
    fun conversationFor(conversationId: String): MlsLeafConversationProcessing? =
        conversations.firstOrNull { it.conversationId == conversationId }
}

/** Why this leaf did not open one application message. A local classification, never a verdict about another device. */
internal enum class MlsLeafRefusalReason {
    /** The message predates this leaf's join epoch (P03-047: history is a separate decision, not a re-send). */
    BeforeThisLeafJoined,

    /** The epoch is older than the retained past-epoch window, so this leaf's message keys are gone. */
    OutsideRetainedEpochs,

    /** The row could not be authenticated, or group state, the directory, or recovery was not ready. */
    GroupStateUnavailable,

    /**
     * The conversation is paused by this device's recorded fork verdict (P04-058/P04-060); the row is
     * held sealed until authorized recovery exists, not judged undecryptable.
     */
    ForkSuspected,
}

/**
 * Whether this leaf's durable group state can still open a ciphertext at one epoch.
 *
 * [Unknown] is the honest answer whenever no local record exists yet; nothing may infer reachability
 * from the server having stored the row.
 */
internal enum class MlsLeafEpochReach {
    Reachable,
    BeforeThisLeafJoined,
    OutsideRetainedEpochs,
    Unknown,
}

/** Past epochs OpenMLS keeps ratchet secrets for (`MaxEpochs(5)`, ADR 0078, `MAX_PAST_EPOCHS` in `native/mls-core`). */
internal const val MAX_RETAINED_PAST_EPOCHS: Long = 5L

/**
 * Reachability of [epoch] for this leaf, given the epoch it joined at and the group's current epoch.
 *
 * A statement about local group state only: it never says the sender's bytes reached any device, and a
 * DS acceptance is not evidence about a leaf. A wider or narrower retention policy must change this
 * helper, the constant above, and ADR 0078 together.
 */
internal fun MlsLeafConversationProcessing.reachFor(epoch: Long, currentEpoch: Long?): MlsLeafEpochReach = when {
    epoch < joinedEpoch -> MlsLeafEpochReach.BeforeThisLeafJoined
    currentEpoch != null && currentEpoch - epoch > MAX_RETAINED_PAST_EPOCHS -> MlsLeafEpochReach.OutsideRetainedEpochs
    else -> MlsLeafEpochReach.Reachable
}

/** `null` state, or a row without an epoch: keep the message sealed and claim nothing about this leaf. */
internal fun MlsLeafConversationProcessing?.reachForOrUnknown(epoch: Long?, currentEpoch: Long?): MlsLeafEpochReach {
    if (this == null || epoch == null) return MlsLeafEpochReach.Unknown
    return reachFor(epoch, currentEpoch)
}

/** One observation to fold into the local leaf ledger. */
internal sealed interface MlsLeafProcessingEvent {
    val deviceId: String
    val conversationId: String
    val epoch: Long

    /** Native durably joined this conversation's group at [epoch] with this leaf. */
    data class Joined(
        override val deviceId: String,
        override val conversationId: String,
        override val epoch: Long,
    ) : MlsLeafProcessingEvent

    /** This leaf authenticated and released one application message at [epoch]. */
    data class Processed(
        override val deviceId: String,
        override val conversationId: String,
        override val epoch: Long,
    ) : MlsLeafProcessingEvent

    /** This leaf did not open one application message at [epoch], for a local reason. */
    data class Refused(
        override val deviceId: String,
        override val conversationId: String,
        override val epoch: Long,
        val reason: MlsLeafRefusalReason,
    ) : MlsLeafProcessingEvent
}

internal sealed interface MlsLeafProcessingMutation {
    /** The ledger changed. */
    data object Applied : MlsLeafProcessingMutation

    /** The ledger already said at least as much; recording it again would be noise. */
    data object Redundant : MlsLeafProcessingMutation

    /** A device id, conversation id, or epoch this build must not persist. */
    data object InvalidInput : MlsLeafProcessingMutation

    /** No signed-in owner or no storage: reporting is unavailable, and no protocol decision follows from it. */
    data object Unavailable : MlsLeafProcessingMutation

    /** The row at this address belongs to another owner or device, or cannot be read: it is never overwritten. */
    data object Conflict : MlsLeafProcessingMutation
}

internal sealed interface MlsLeafProcessingStatus {
    /** The ledger of this device, with `null` when nothing has been recorded for that device yet. */
    data class Available(val record: MlsLeafProcessingRecord?) : MlsLeafProcessingStatus

    data object Unavailable : MlsLeafProcessingStatus
}

/**
 * Durable, owner-bound, single-device ledger of MLS leaf processing.
 *
 * Reporting metadata, also used to select candidates for cadence and user-requested recovery. It is
 * not an authoritative joined-group roster: missed writes, bounded retention and independent instances
 * can omit entries. It must never grant a weaker crypto path. The mutex is per store instance, not a
 * process-wide or cross-process transaction; the counters are observations, not an audit trail.
 */
internal interface MlsLeafProcessingStore {
    suspend fun record(event: MlsLeafProcessingEvent): MlsLeafProcessingMutation
    suspend fun status(deviceId: String): MlsLeafProcessingStatus

    /**
     * Whether the local leaf of this installation may try to open one epoch of [conversationId] at all
     * (P03-047), without the caller naming its device id.
     *
     * Reporting and wording only: an unreachable epoch keeps the row sealed, and a reachable answer
     * grants nothing — the receive path still authenticates or refuses. Ambiguity (two local rows that
     * disagree, a foreign owner, no signed-in account) is [MlsLeafEpochReach.Unknown], never a guess.
     */
    suspend fun reachFor(conversationId: String, epoch: Long): MlsLeafEpochReach
}

/** Fail-closed default for manual construction and targets without the durable MLS receive path. */
internal object UnavailableMlsLeafProcessingStore : MlsLeafProcessingStore {
    override suspend fun record(event: MlsLeafProcessingEvent): MlsLeafProcessingMutation =
        MlsLeafProcessingMutation.Unavailable

    override suspend fun status(deviceId: String): MlsLeafProcessingStatus = MlsLeafProcessingStatus.Unavailable

    override suspend fun reachFor(conversationId: String, epoch: Long): MlsLeafEpochReach = MlsLeafEpochReach.Unknown
}

/**
 * Keeps the ledger in the existing owner-scoped metadata table, one row per local device.
 *
 * No MLS table and no Room schema change is needed: the row is opaque per-owner metadata, the owner id
 * is duplicated inside the value so a stale row cannot be read by the next account, and every read
 * re-validates the device id it was asked for. The list is bounded so a long-lived install cannot grow
 * one metadata value without bound; entries may be dropped. Reach falls back to [MlsLeafEpochReach.Unknown],
 * and candidate scans can miss groups; this ledger is not a complete membership roster.
 */
internal class RoomMlsLeafProcessingStore(
    private val metadata: MetadataDao,
    private val ownerId: () -> String?,
) : MlsLeafProcessingStore {

    private val mutex = Mutex()

    override suspend fun record(event: MlsLeafProcessingEvent): MlsLeafProcessingMutation {
        val owner = currentOwner() ?: return MlsLeafProcessingMutation.Unavailable
        if (!event.isWellFormed()) return MlsLeafProcessingMutation.InvalidInput
        return mutex.withLock {
            val name = metadataName(event.deviceId)
            val stored = when (val read = read(owner, event.deviceId, name)) {
                is LeafRow.Missing -> LeafDto(ownerId = owner, deviceId = event.deviceId)
                is LeafRow.Found -> read.dto
                // Another owner's or another device's bytes, or a value this build cannot read: never
                // overwrite what is not ours to rewrite.
                LeafRow.Unusable -> return@withLock MlsLeafProcessingMutation.Conflict
            }
            val folded = fold(stored.conversations, event)
            if (folded == stored.conversations) return@withLock MlsLeafProcessingMutation.Redundant
            val next = stored.copy(conversations = folded.sortedBy { it.conversationId })
            try {
                metadata.put(MetadataEntity(name = name, value = json.encodeToString(next)))
                MlsLeafProcessingMutation.Applied
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                MlsLeafProcessingMutation.Unavailable
            }
        }
    }

    override suspend fun status(deviceId: String): MlsLeafProcessingStatus {
        val owner = currentOwner() ?: return MlsLeafProcessingStatus.Unavailable
        if (!deviceId.isSafeComponent()) return MlsLeafProcessingStatus.Unavailable
        return when (val read = read(owner, deviceId, metadataName(deviceId))) {
            // Nothing recorded for this leaf: an honest "no record", not a claim that this leaf
            // joined at epoch zero. Callers fall back to MlsLeafEpochReach.Unknown.
            is LeafRow.Missing -> MlsLeafProcessingStatus.Available(null)
            is LeafRow.Found -> MlsLeafProcessingStatus.Available(
                MlsLeafProcessingRecord(
                    deviceId = read.dto.deviceId,
                    conversations = read.dto.conversations.map { it.toDomain() },
                    mayBeTruncated = read.dto.conversations.size >= MAX_TRACKED_CONVERSATIONS,
                ),
            )
            // A row we cannot attribute to this owner and device is a storage problem, not an empty
            // ledger; reporting "unknown" from it would invent a fact.
            LeafRow.Unusable -> MlsLeafProcessingStatus.Unavailable
        }
    }

    /**
     * Resolves one conversation from every local leaf row this owner owns. Two rows that disagree is a
     * storage problem, so the answer degrades to [MlsLeafEpochReach.Unknown] rather than picking one.
     */
    override suspend fun reachFor(conversationId: String, epoch: Long): MlsLeafEpochReach {
        val owner = currentOwner() ?: return MlsLeafEpochReach.Unknown
        if (!conversationId.isSafeComponent()) return MlsLeafEpochReach.Unknown
        val rows = try {
            metadata.observeByPrefix(METADATA_PREFIX).first()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return MlsLeafEpochReach.Unknown
        }
        if (rows.size > MAX_TRACKED_DEVICES) return MlsLeafEpochReach.Unknown
        val reaches = mutableListOf<MlsLeafEpochReach>()
        for (row in rows) {
            val decoded = try {
                json.decodeFromString<LeafDto>(row.value)
            } catch (_: Exception) {
                return MlsLeafEpochReach.Unknown
            }
            // A row of another account is not this install's business, and a row whose device does not
            // match its address cannot be attributed: both make the whole answer untrustworthy.
            if (decoded.ownerId != owner || !decoded.isValid()) return MlsLeafEpochReach.Unknown
            if (METADATA_PREFIX + decoded.deviceId != row.name || !decoded.deviceId.isSafeComponent()) {
                return MlsLeafEpochReach.Unknown
            }
            val entry = decoded.conversations.firstOrNull { it.conversationId == conversationId } ?: continue
            // The newest epoch this leaf *opened* stands in for the group's current epoch: it is the
            // only local bound, and a message from a later epoch is never called history by it.
            val currentEpoch = entry.lastProcessedEpoch ?: entry.joinedEpoch ?: UNKNOWN_JOINED_EPOCH
            reaches += entry.toDomain().reachFor(epoch, currentEpoch)
        }
        val distinct = reaches.distinct().filterNot { it == MlsLeafEpochReach.Unknown }
        return when {
            // Nobody local can answer, or two leaves answer differently: the reporter stays silent.
            distinct.size != 1 -> MlsLeafEpochReach.Unknown
            else -> distinct.first()
        }
    }

    /** Reads and validates one row: whose it is, and whether this build can make sense of it. */
    private suspend fun read(owner: String, deviceId: String, name: String): LeafRow {
        val raw = try {
            metadata.get(name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return LeafRow.Unusable
        } ?: return LeafRow.Missing
        return try {
            val decoded = json.decodeFromString<LeafDto>(raw)
            if (decoded.ownerId == owner && decoded.deviceId == deviceId && decoded.isValid()) {
                LeafRow.Found(decoded)
            } else LeafRow.Unusable
        } catch (_: Exception) {
            LeafRow.Unusable
        }
    }

    private sealed interface LeafRow {
        data object Missing : LeafRow
        data class Found(val dto: LeafDto) : LeafRow
        data object Unusable : LeafRow
    }

    private fun LeafDto.isValid(): Boolean =
        deviceId.isSafeComponent() && conversations.size <= MAX_TRACKED_CONVERSATIONS &&
            conversations.map { it.conversationId }.toSet().size == conversations.size &&
            conversations.all {
                it.conversationId.isSafeComponent() &&
                    (it.joinedEpoch == null || it.joinedEpoch >= MIN_EPOCH) &&
                    (it.lastProcessedEpoch == null || it.lastProcessedEpoch >= MIN_EPOCH) &&
                    it.processedMessages in 0..MAX_COUNT && it.refusedMessages in 0..MAX_COUNT
            }

    private fun currentOwner(): String? = ownerId()?.takeIf { it.isNotBlank() && it.length <= MAX_IDENTIFIER }

    private fun metadataName(deviceId: String): String = METADATA_PREFIX + deviceId

    /**
     * Folds one observation into the bounded list, newest information per field: a join is recorded
     * once, the processed epoch only moves forward, and counters saturate instead of wrapping. An
     * untouched entry keeps its place, so [MlsLeafProcessingMutation.Redundant] means "nothing new was
     * said" — the only mutation-free outcome a caller may ignore.
     */
    private fun fold(
        conversations: List<LeafConversationDto>,
        event: MlsLeafProcessingEvent,
    ): List<LeafConversationDto> {
        val existing = conversations.firstOrNull { it.conversationId == event.conversationId }
        val current = existing ?: LeafConversationDto(conversationId = event.conversationId)
        val updated = when (event) {
            // A later Welcome for an already-joined conversation replaces native state, which the
            // DS receipt proves; the local ledger keeps the first join, because that is the bound
            // "was this message here before I arrived?" needs.
            is MlsLeafProcessingEvent.Joined ->
                if (current.joinedEpoch == null) current.copy(joinedEpoch = event.epoch) else current

            is MlsLeafProcessingEvent.Processed -> current.copy(
                lastProcessedEpoch = maxOf(current.lastProcessedEpoch ?: 0L, event.epoch),
                processedMessages = current.processedMessages.saturatingIncrement(),
            )

            is MlsLeafProcessingEvent.Refused -> current.copy(
                refusedMessages = current.refusedMessages.saturatingIncrement(),
            )
        }
        if (existing != null && updated == current) return conversations
        val replaced = conversations.filterNot { it.conversationId == event.conversationId } + updated
        return if (replaced.size <= MAX_TRACKED_CONVERSATIONS) {
            replaced
        } else {
            replaced
                .sortedWith(
                    compareByDescending<LeafConversationDto> { it.lastProcessedEpoch ?: it.joinedEpoch ?: 0L }
                        .thenByDescending { it.processedMessages + it.refusedMessages },
                )
                .take(MAX_TRACKED_CONVERSATIONS)
        }
    }

    private fun Int.saturatingIncrement(): Int = if (this >= MAX_COUNT) this else this + 1

    private fun MlsLeafProcessingEvent.isWellFormed(): Boolean =
        deviceId.isSafeComponent() && conversationId.isSafeComponent() && epoch >= MIN_EPOCH

    private fun String.isSafeComponent(): Boolean =
        isNotEmpty() && length <= MAX_IDENTIFIER && !any { it == '/' || it == '\n' || it == '\r' }

    @Serializable
    private data class LeafDto(
        val ownerId: String,
        val deviceId: String,
        val conversations: List<LeafConversationDto> = emptyList(),
    )

    @Serializable
    private data class LeafConversationDto(
        val conversationId: String,
        /** `null` when a message was seen before any join was recorded for this conversation. */
        val joinedEpoch: Long? = null,
        val lastProcessedEpoch: Long? = null,
        val processedMessages: Int = 0,
        val refusedMessages: Int = 0,
    ) {
        fun toDomain(): MlsLeafConversationProcessing = MlsLeafConversationProcessing(
            conversationId = conversationId,
            joinedEpoch = joinedEpoch ?: UNKNOWN_JOINED_EPOCH,
            lastProcessedEpoch = lastProcessedEpoch,
            processedMessages = processedMessages,
            refusedMessages = refusedMessages,
        )
    }

    private companion object {
        const val METADATA_PREFIX = "mls_leaf_processing/"
        const val MAX_TRACKED_CONVERSATIONS = 64

        /** More local device rows than this is not a state the reporter reasons about. */
        const val MAX_TRACKED_DEVICES = 8
        const val MAX_IDENTIFIER = 128
        const val MAX_COUNT = Int.MAX_VALUE / 2
        const val MIN_EPOCH = 1L

        /** A join that was never observed. Below every real epoch, so nothing is ever declared too old. */
        const val UNKNOWN_JOINED_EPOCH = 0L
        val json = Json { ignoreUnknownKeys = false }
    }
}
