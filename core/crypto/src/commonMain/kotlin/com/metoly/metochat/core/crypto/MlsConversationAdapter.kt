@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.crypto

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import kotlin.jvm.JvmInline

/**
 * Narrow application port to the Rust-owned MLS core.
 *
 * These contracts contain application identifiers, bounded/caller-validated byte arrays,
 * configuration and typed results only. They must never grow OpenMLS, UniFFI, Rust
 * storage/provider, private-key, group-state or exporter-secret byte types. Implementations must use
 * [SerializedMlsConversationAdapter] or an equivalent process-shared keyed serializer so every
 * operation for one mutable group snapshot is admitted together. The adapter does not perform
 * network I/O; delivery ordering remains the data layer/Delivery Service's concern.
 */
public interface MlsConversationAdapter {
    /** Creates a new local MLS group for [request]'s conversation and device. */
    public suspend fun createGroup(request: MlsCreateGroupRequest): MlsResult<MlsGroupState>

    /**
     * Joins from a Welcome only after policy has approved it and the Delivery Service accepted its
     * corresponding commit. The adapter must match the receipt hash to the exact Welcome commit;
     * the DS sequence is an ordering coordinate, never an MLS epoch or validity proof.
     */
    public suspend fun joinGroup(request: MlsJoinGroupRequest): MlsResult<MlsGroupState>

    /** Stages one membership/self-update proposal; it does not commit or advance the epoch. */
    public suspend fun propose(request: MlsProposeRequest): MlsResult<MlsProposalOutput>

    /** Builds a pending commit for the selected staged operations; it does not merge the commit. */
    public suspend fun commit(request: MlsCommitRequest): MlsResult<MlsCommitOutput>

    /**
     * Merges a staged local or received commit only after the caller supplies the DS receipt for
     * those exact commit bytes. The implementation must match the receipt hash locally and must
     * not treat its sequence as the MLS epoch or as cryptographic validity proof.
     */
    public suspend fun merge(request: MlsMergeRequest): MlsResult<MlsGroupState>

    /** Encrypts an MLS application message; neither caller nor implementation may log or persist plaintext. */
    public suspend fun encrypt(request: MlsEncryptRequest): MlsResult<MlsEncryptedOutput>

    /**
     * Processes one bounded inbound MLS message. Handshake content is staged, not merged here.
     * Application plaintext must not be released to UI until the caller's durable receive
     * transaction commits; callers should clear the returned byte array after use.
     */
    public suspend fun process(request: MlsProcessRequest): MlsResult<MlsProcessedContent>

    /**
     * Exports a group-scoped secret into Rust-owned opaque state. Raw exporter bytes must never
     * cross this contract; the returned reference is only usable by another Rust-owned operation.
     */
    public suspend fun exportSecret(request: MlsExportRequest): MlsResult<MlsSecretRef>
}

/** A local account/device identity binding; contains no private credential material. */
public data class MlsLocalIdentity(
    public val accountId: UserId,
    public val deviceId: String,
)

/** Stable local reference to a group; this is an identifier, not a Rust pointer or serialized state. */
@JvmInline
public value class MlsGroupRef(public val value: String)

/** Stable adapter-owned reference to a member; callers do not address OpenMLS leaf indices. */
@JvmInline
public value class MlsMemberRef(public val value: String)

/** Opaque local reference to a pending proposal or staged/pending commit. */
@JvmInline
public value class MlsOperationRef(public val value: String)

/** MLS epoch. Kept distinct from [MlsDeliverySequence]. */
@JvmInline
public value class MlsEpoch(public val value: Long)

/** Delivery Service ordering sequence. It is not an MLS epoch or cryptographic validity proof. */
@JvmInline
public value class MlsDeliverySequence(public val value: Long)

/** Copy-owning commit digest supplied by the DS receipt and checked against the staged MLS bytes. */
public class MlsCommitHash(bytes: ByteArray) {
    private val content: ByteArray = bytes.copyOf()

    /** Returns a copy for local comparison; the DS value alone is not cryptographic validation. */
    public fun copyBytes(): ByteArray = content.copyOf()
}

/** DS ordering receipt for the exact commit bytes; it says nothing about credential validity. */
public data class MlsAcceptedCommitReceipt(
    public val sequence: MlsDeliverySequence,
    public val commitHash: MlsCommitHash,
)

/** Opaque Rust-owned exporter-secret reference; never contains secret bytes. */
@JvmInline
public value class MlsSecretRef(public val value: String)

/** Copy-owning container for public encoded MLS protocol data (never plaintext or private state). */
public class MlsProtocolBytes(bytes: ByteArray) {
    private val content: ByteArray = bytes.copyOf()

    /** Returns a copy suitable for transport or an FFI call. */
    public fun copyBytes(): ByteArray = content.copyOf()
}

public data class MlsGroupState(
    public val group: MlsGroupRef,
    public val epoch: MlsEpoch,
)

public data class MlsCreateGroupRequest(
    public val conversationId: ConversationId,
    public val localIdentity: MlsLocalIdentity,
)

public data class MlsJoinGroupRequest(
    public val conversationId: ConversationId,
    public val localIdentity: MlsLocalIdentity,
    public val acceptedWelcome: MlsProtocolBytes,
    public val acceptedCommit: MlsAcceptedCommitReceipt,
)

/** High-level membership intent; no OpenMLS proposal or credential type crosses the port. */
public sealed interface MlsProposalIntent {
    /** [keyPackage] is public protocol data; private KeyPackage material remains in Rust storage. */
    public data class AddDevice(
        public val accountId: UserId,
        public val deviceId: String,
        public val keyPackage: MlsProtocolBytes,
    ) : MlsProposalIntent

    /** Removes a member resolved by the adapter, not by an OpenMLS leaf index supplied by UI. */
    public data class RemoveDevice(public val member: MlsMemberRef) : MlsProposalIntent

    public data object SelfUpdate : MlsProposalIntent
}

public data class MlsProposeRequest(
    public val group: MlsGroupRef,
    public val intent: MlsProposalIntent,
)

public data class MlsProposalOutput(
    public val operation: MlsOperationRef,
    public val message: MlsProtocolBytes,
)

public data class MlsCommitRequest(
    public val group: MlsGroupRef,
    public val operations: List<MlsOperationRef>,
)

public data class MlsCommitOutput(
    public val operation: MlsOperationRef,
    public val message: MlsProtocolBytes,
    /** Withhold these until the matching commit is accepted by the Delivery Service. */
    public val welcomes: List<MlsProtocolBytes>,
)

public data class MlsMergeRequest(
    public val group: MlsGroupRef,
    public val operation: MlsOperationRef,
    public val acceptedCommit: MlsAcceptedCommitReceipt,
)

public data class MlsEncryptRequest(
    public val group: MlsGroupRef,
    public val plaintext: ByteArray,
    public val authenticatedData: ByteArray,
)

public data class MlsEncryptedOutput(
    public val message: MlsProtocolBytes,
    public val epoch: MlsEpoch,
)

public data class MlsProcessRequest(
    public val group: MlsGroupRef,
    public val message: MlsProtocolBytes,
)

public sealed interface MlsProcessedContent {
    public data class Application(
        public val plaintext: ByteArray,
        public val epoch: MlsEpoch,
        public val sender: MlsMemberRef,
    ) : MlsProcessedContent

    /** A received proposal is staged and requires application policy before a commit. */
    public data class ProposalStaged(public val operation: MlsOperationRef) : MlsProcessedContent

    /** A received commit is staged and requires validation plus DS ordering before merge. */
    public data class CommitStaged(
        public val operation: MlsOperationRef,
        public val priorEpoch: MlsEpoch,
    ) : MlsProcessedContent
}

public data class MlsExportRequest(
    public val group: MlsGroupRef,
    public val label: String,
    public val context: ByteArray,
    public val requestedLength: Int,
)

/** Stable error categories at the adapter boundary; P03-011 completes product-level mapping. */
public sealed interface MlsAdapterError {
    public data object InvalidInput : MlsAdapterError
    public data object InvalidMessage : MlsAdapterError
    public data object UnsupportedSuite : MlsAdapterError
    public data object GroupNotFound : MlsAdapterError
    public data object WrongConversation : MlsAdapterError
    public data object UntrustedCredential : MlsAdapterError
    public data object KeyPackageUnavailable : MlsAdapterError
    public data object CommitNotAccepted : MlsAdapterError
    public data object DeliveryOrderConflict : MlsAdapterError
    public data object ForkSuspected : MlsAdapterError
    public data object VaultLocked : MlsAdapterError
    public data object StorageUnavailable : MlsAdapterError
    public data object StorageCorrupt : MlsAdapterError
    public data object InternalFailure : MlsAdapterError
}

/** Error values deliberately contain no raw native exception, secret, or implementation detail. */
public sealed interface MlsResult<out T> {
    public data class Success<T>(public val value: T) : MlsResult<T>
    public data class Failure(public val error: MlsAdapterError) : MlsResult<Nothing>
}
