@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import kotlin.time.Instant

/** Per-installation, opaque Commit/Welcome relay, not an MLS validator or a send permit.
 * The native product coordinator checks the previous epoch, frozen signer pins, claimed package
 * references and durable merge/join before calling either ACK. This source never verifies those
 * checks; SQL receipts cannot attest native transitions or satisfy verify-before-send. */
public interface MlsEpochCommitRemoteDataSource {
    /** Claim exactly one new member's package, bound to this conversation, Commit ID and sender
     * installation. Retry the exact claim, never substitute a consumed package. */
    public suspend fun claimPackage(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        recipientUserId: String, recipientDeviceId: String, expectedRevision: Long,
        expectedSignatureKey: String,
    ): MlsClaimedKeyPackageDto

    /** Claim the COMPLETE sorted target installation set in ONE PostgreSQL transaction.
     * A failed later device rolls back earlier claims; there is no sequential fallback.
     * The caller checks each response against its signed target roster before native staging. */
    public suspend fun claimPackages(
        senderDeviceId: String, conversationId: String, commitId: String, fromEpoch: Long,
        targets: List<MlsWireRecipientDto>,
    ): List<MlsClaimedKeyPackageDto>

    /** Native must persist its pending Commit, Welcome and outbox before publication. */
    public suspend fun publish(prepared: MlsPreparedEpochCommitDto): MlsEpochCommitDto

    /** Resolve an uncertain publish result by comparing every byte/field with the native row. */
    public suspend fun confirm(conversationId: String, commitId: String, senderDeviceId: String): MlsEpochCommitDto?

    /** Read only the matching target installation's Welcome. Never return it to other members. */
    public suspend fun welcome(conversationId: String, commitId: String, recipientDeviceId: String): MlsEpochWelcomeDto?

    public suspend fun welcomeInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant? = null,
        beforeCommitId: String? = null, limit: Int = 50,
    ): List<MlsEpochWelcomeDto>

    /** A signed-in target's server-ACKed but unactivated Commit IDs, including Welcomes ACKed
     * by older clients. Each hint MUST fetch its exact Welcome and verify it in the owner-bound
     * native store before activation; this page never authorizes a native join or send. */
    public suspend fun acknowledgedTargetActivationInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant? = null,
        beforeCommitId: String? = null, limit: Int = 50,
    ): List<MlsAckedTargetActivationHintDto>

    /** Returns no boundary unless THIS account's server exit predates its exact pending
     * KeyPackage-backed Welcome. An omitted implementation cannot replace an old native group. */
    public suspend fun rejoinExitBoundary(
        recipientDeviceId: String, conversationId: String, commitId: String, packageRef: String,
    ): MlsGroupExitBoundaryDto? = null

    /** Only an unacknowledged retained installation may enumerate its pending Commit IDs.
     * Fetch signed bytes via [eventsAfter]; this metadata NEVER authorizes an ACK or send. */
    public suspend fun pendingCommitInbox(
        recipientDeviceId: String, beforeCreatedAt: Instant? = null,
        beforeCommitId: String? = null, limit: Int = 50,
    ): List<MlsPendingCommitInboxDto>

    /** Only AFTER the native previous group processes and durably merges the exact Commit. */
    public suspend fun acknowledgeCommit(conversationId: String, commitId: String, recipientDeviceId: String): Boolean

    /** Only AFTER the native added installation durably validates/joins its exact Welcome. */
    public suspend fun acknowledgeWelcome(conversationId: String, commitId: String, recipientDeviceId: String): Boolean

    /** The author (after its native Commit ACK) or an exact new target (after native Welcome
     * join and its server ACK) may finalize the immutable Commit. All target receipts and the
     * author's own receipt are required; offline retained ACKs are retried through signed native
     * replay. This RPC itself proves no MLS signature and grants no send permission. */
    public suspend fun activate(conversationId: String, commitId: String, senderDeviceId: String): Boolean

    /** Order is shared across application wires and Commits. A bad tuple/kind must STOP native
     * processing; no timestamp sort, skipping, advance-on-receipt or plaintext fallback. */
    public suspend fun eventsAfter(
        conversationId: String, recipientDeviceId: String,
        afterDeliveryOrder: Long? = null, limit: Int = 50,
    ): List<MlsEpochEventDto>
}
