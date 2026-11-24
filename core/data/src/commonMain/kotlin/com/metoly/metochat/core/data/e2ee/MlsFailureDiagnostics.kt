@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure
import com.metoly.metochat.core.data.message.DeliveryUnknownException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Stable, payload-free codes used by MLS diagnostics.
 *
 * The value is an intentionally small allow-list, not an exception class name or a server/backend
 * message. MLS logs may include one of these codes and bounded diagnostic identifiers only; they must
 * never attach a Throwable to a Kermit call.
 */
internal enum class MlsFailureCode(
    val value: String,
) {
    Cancelled("cancelled"),
    Timeout("timeout"),
    InvalidInput("invalid_input"),
    OwnerUnavailable("owner_unavailable"),
    OwnerChanged("owner_changed"),
    DeviceIdentityUnavailable("device_identity_unavailable"),
    StaleBinding("stale_binding"),
    ProviderUnavailable("provider_unavailable"),
    StorageUnavailable("storage_unavailable"),
    StorageInvalidInput("storage_invalid_input"),
    StorageCorrupt("storage_corrupt"),
    GroupUnavailable("group_unavailable"),
    GroupDeleted("group_deleted"),
    GroupStateMissing("group_state_missing"),
    CredentialUnavailable("credential_unavailable"),
    OwnLeafMissing("own_leaf_missing"),
    SigningKeyMissing("signing_key_missing"),
    GroupAlreadyExists("group_already_exists"),
    WrongGroup("wrong_group"),
    MessageInvalid("message_invalid"),
    UnsupportedContent("unsupported_content"),
    OperationUnavailable("operation_unavailable"),
    AlreadyExists("already_exists"),
    ConstraintViolation("constraint_violation"),
    StaleEpoch("stale_epoch"),
    NotAMember("not_a_member"),
    MemberKeyUnavailable("member_key_unavailable"),
    /** The DS refused a claim or a commit because the KeyPackage is consumed, or past its lifetime. */
    KeyPackageUnavailable("key_package_unavailable"),
    /**
     * The DS refused to move a device's live KeyPackage stock across a bound it owns: the mailbox ceiling on the
     * publish side (P03-019) and the drain floor on the claim side (P03-023). One code for both because the reply
     * is the same — the bound is the server's, and retrying cannot move it.
     */
    KeyPackageQuotaExceeded("key_package_quota_exceeded"),
    /** `register_mls_device`: the account opened its share of new devices in the current window (P02-036). */
    DeviceRegistrationQuotaExceeded("device_registration_quota_exceeded"),
    /** `register_mls_device`: this device rotated more times than its window allows (P02-037). */
    KeyUpdateQuotaExceeded("key_update_quota_exceeded"),
    /** The DS refused an Add because the group is at the 150-leaf ceiling (P03-021b). */
    GroupLeafLimitExceeded("group_leaf_limit_exceeded"),
    /**
     * Two commits were accepted for one epoch, so this device's view of the group may have diverged. Named
     * apart from `already_exists` because the recovery differs: this one means catch up from the ledger.
     */
    ForkSuspected("fork_suspected"),
    /**
     * The device tried to register a ciphersuite other than ADR 0064's selection. Named separately from
     * `invalid_input` because it means the two ends disagree about the protocol, not that a field was malformed:
     * the fix is a build or a server change, never a retry. Only visible now that `register_mls_device` raises
     * `EE020` with an ERRCODE (P03-093).
     */
    CipherSuiteUnsupported("cipher_suite_unsupported"),
    /**
     * The directory returned a device row this build cannot interpret. Reported rather than dropped on the
     * commit path: an unreadable row and an absent device look identical in the resulting list, and treating the
     * first as the second omits a live device from an Add — the device is then left out of the group while the
     * sender believes the group is complete (P03-021a).
     */
    DirectoryRowUnrecognized("directory_row_unrecognized"),
    /**
     * A conversation's own write budget is spent (P03-055). Distinct from a KeyPackage quota: the ceiling here
     * is a window that reopens by itself, so the reply to the user is "wait", not "your group is too big" and
     * not "your stock is gone".
     */
    ConversationWriteQuotaExceeded("conversation_write_quota_exceeded"),
    /**
     * A group Commit event row this build cannot interpret (P03-049). Mirrors [DirectoryRowUnrecognized] for the
     * epoch stream: skipping an unreadable Commit event would advance the sync round as if the device had joined
     * that epoch, so the read fails instead and the group state stays exactly where it was.
     */
    GroupCommitRowUnrecognized("group_commit_row_unrecognized"),
    /**
     * The bounded commit-event page came back without moving this device's epoch forward (P03-049). The cursor is
     * the local group epoch, so a page that cannot advance it would be re-read forever; refusing makes the
     * livelock visible rather than silent.
     */
    GroupCommitCatchUpStalled("group_commit_catch_up_stalled"),
    /** A later DS event explicitly superseded this row; discard it before decoding its Welcome. */
    GroupCommitSuperseded("group_commit_superseded"),
    /**
     * The server redacted a Welcome this device actually needs (P03-096). Distinct from a redaction working as
     * designed: existing members receive a blank `welcome` and never read it, so only an invitee's blank is a
     * defect — and it is the caller's own device list that says so.
     */
    GroupCommitWelcomeRedacted("group_commit_welcome_redacted"),
    /**
     * The server refused a commit-event page request because its size was out of range (P03-049). A client bug,
     * not a state to wait out: the page size this build sends is a constant, so retrying sends the same refusal.
     */
    GroupCommitPageInvalid("group_commit_page_invalid"),
    SealFailed("seal_failed"),
    ConfirmationUnknown("confirmation_unknown"),
    DeliveryUnknown("delivery_unknown"),
    RemoteRefused("remote_refused"),
    SessionExpired("session_expired"),
    NetworkUnavailable("network_unavailable"),
    NativeLibraryUnavailable("native_library_unavailable"),
    BindingContractMismatch("binding_contract_mismatch"),
    AbiVersionMismatch("abi_version_mismatch"),
    UnexpectedFailure("unexpected_failure"),
    InternalFailure("internal_failure"),
}

/**
 * Converts an arbitrary MLS-adjacent failure to the bounded diagnostic vocabulary.
 *
 * This function deliberately does not inspect [Throwable.message], its class name, a cause, or a
 * stack trace. Remote domain codes are collapsed to [MlsFailureCode.RemoteRefused] because server
 * error text/codes are not part of this local logging contract.
 */
internal fun Throwable.mlsFailureCode(): MlsFailureCode = when {
    this is DeliveryUnknownException -> MlsFailureCode.DeliveryUnknown
    this is TimeoutCancellationException -> MlsFailureCode.Timeout
    this is CancellationException -> MlsFailureCode.Cancelled
    this is IllegalArgumentException -> MlsFailureCode.InvalidInput
    else -> when (toRemoteFailure()) {
        is RemoteFailure.Domain -> MlsFailureCode.RemoteRefused
        RemoteFailure.SessionExpired -> MlsFailureCode.SessionExpired
        RemoteFailure.Network -> MlsFailureCode.NetworkUnavailable
        RemoteFailure.Unknown -> MlsFailureCode.UnexpectedFailure
    }
}

internal fun GroupMessageRefusal.mlsFailureCode(): MlsFailureCode = when (this) {
    GroupMessageRefusal.STALE_EPOCH -> MlsFailureCode.StaleEpoch
    GroupMessageRefusal.NOT_A_MEMBER -> MlsFailureCode.NotAMember
    GroupMessageRefusal.MEMBER_KEY_UNAVAILABLE -> MlsFailureCode.MemberKeyUnavailable
    GroupMessageRefusal.ALREADY_PUBLISHED -> MlsFailureCode.AlreadyExists
    GroupMessageRefusal.INVALID -> MlsFailureCode.MessageInvalid
    GroupMessageRefusal.FAILED -> MlsFailureCode.SealFailed
}

internal fun MlsStorageRefusal.mlsFailureCode(): MlsFailureCode = when (this) {
    MlsStorageRefusal.OwnerUnavailable -> MlsFailureCode.OwnerUnavailable
    MlsStorageRefusal.NoMasterKey -> MlsFailureCode.StorageUnavailable
    is MlsStorageRefusal.Vault -> MlsFailureCode.StorageUnavailable
    MlsStorageRefusal.Unreadable -> MlsFailureCode.StorageCorrupt
    MlsStorageRefusal.NotAuthenticated -> MlsFailureCode.StorageCorrupt
    is MlsStorageRefusal.UnknownSchemaGeneration -> MlsFailureCode.StorageCorrupt
    MlsStorageRefusal.InvalidAddress -> MlsFailureCode.StorageInvalidInput
}

internal fun MlsAtomicCommitWriteRefusal.mlsFailureCode(): MlsFailureCode = when (this) {
    MlsAtomicCommitWriteRefusal.AlreadyExists -> MlsFailureCode.AlreadyExists
    MlsAtomicCommitWriteRefusal.ConstraintViolation -> MlsFailureCode.ConstraintViolation
    MlsAtomicCommitWriteRefusal.OwnerChanged -> MlsFailureCode.OwnerChanged
    is MlsAtomicCommitWriteRefusal.GroupState -> reason.mlsFailureCode()
    MlsAtomicCommitWriteRefusal.Unavailable -> MlsFailureCode.StorageUnavailable
}

internal fun MlsAtomicCommitRefusal.mlsFailureCode(): MlsFailureCode = when (this) {
    MlsAtomicCommitRefusal.InvalidInput -> MlsFailureCode.InvalidInput
    is MlsAtomicCommitRefusal.GroupState -> reason.mlsFailureCode()
    is MlsAtomicCommitRefusal.Write -> reason.mlsFailureCode()
}
