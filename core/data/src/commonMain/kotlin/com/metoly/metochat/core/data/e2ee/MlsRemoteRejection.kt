@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.common.RemoteFailure
import com.metoly.metochat.core.data.common.toRemoteFailure

/**
 * A typed reading of a database refusal, so a caller can tell retryable uncertainty from a permanent
 * rejection (P03-011).
 *
 * WHY IT IS KEYED BY RPC. The migration history reuses SQLSTATEs across functions. `EE023` is
 * `invalid_mls_key_package` in `publish_mls_key_package`, `invalid_mls_device_id` in the stock read, and
 * `mls_device_key_history is append-only` in the key-history guard; `EE022` is `device_not_registered` for the
 * mailbox and `mls_devices row not found` for `revoke_mls_device`. A mapping from code alone would therefore be
 * a guess — one meaning would be chosen and the other two would be logged and retried wrongly. Each entry names
 * the function that raised it, and the classifier only matches an entry whose `rpc` is the one that was called,
 * which the call site always knows.
 *
 * WHY IT IS NOT A LOG FIELD. `Throwable.mlsFailureCode()` deliberately collapses remote refusals to
 * `RemoteRefused`: server-supplied text is not part of the MLS logging contract (P03-034). This enum keeps that
 * rule intact — it reads only [RemoteFailure.Domain]'s bounded code and produces a *local* [MlsFailureCode];
 * nothing here copies a server message into a log line. Its purpose is control flow, not diagnostics.
 */
internal enum class MlsRemoteRejection(
    val rpc: String,
    val sqlState: String,
    val code: MlsFailureCode,
    /**
     * `true` means a retry could succeed without a human or an owner action: the state the RPC refused against is
     * itself transient (a session, a mailbox row another committer just took, an epoch behind the ledger).
     * `false` means retrying now repeats the refusal, so a caller must stop rather than spend attempts.
     */
    val retryable: Boolean,
) {
    /** `publish_mls_key_package`: no session. Refresh, then publish again. */
    PublishUnauthenticated("publish_mls_key_package", "EE401", MlsFailureCode.SessionExpired, true),

    /** `publish_mls_key_package`: malformed bytes, wrong suite, or an oversized package — never self-healing. */
    PublishInputInvalid("publish_mls_key_package", "EE023", MlsFailureCode.InvalidInput, false),

    /**
     * `publish_mls_key_package`: no `pending_approval`/`active` device row — a revoked or never-approved
     * credential. `device_not_registered`, which is what `EE022` means in this function.
     */
    PublishCredentialRejected("publish_mls_key_package", "EE022", MlsFailureCode.CredentialUnavailable, false),

    /** `publish_mls_key_package`: the mailbox already holds the ceiling of live packages (ADR 0078 §1). */
    PublishQuotaExceeded("publish_mls_key_package", "EE026", MlsFailureCode.KeyPackageQuotaExceeded, false),

    // The three device-registration RPCs. These codes reach the client only after P03-093, which added the
    // ERRCODE clauses; before it, `register_mls_device` refused 8 different reasons all as `P0001`.

    /** `register_mls_device`: no session. */
    RegisterUnauthenticated("register_mls_device", "EE401", MlsFailureCode.SessionExpired, true),

    /** `register_mls_device`: malformed device id. */
    RegisterDeviceIdInvalid("register_mls_device", "EE015", MlsFailureCode.InvalidInput, false),

    /** `register_mls_device`: the ciphersuite is not ADR 0064's selection — a protocol disagreement, not a typo. */
    RegisterSuiteUnsupported("register_mls_device", "EE020", MlsFailureCode.CipherSuiteUnsupported, false),

    /** `register_mls_device`: the native layer produced no proof of key possession. */
    RegisterProofMissing("register_mls_device", "EE019", MlsFailureCode.InvalidInput, false),

    /** `register_mls_device`: the challenge id is not one this account was issued. */
    RegisterChallengeUnknown("register_mls_device", "EE016", MlsFailureCode.OperationUnavailable, false),

    /** `register_mls_device`: the challenge was already spent — reissue, do not resend. */
    RegisterChallengeConsumed("register_mls_device", "EE017", MlsFailureCode.StaleBinding, false),

    /** `register_mls_device`: the challenge aged out. A fresh one fixes it, so the pass is not dead. */
    RegisterChallengeExpired("register_mls_device", "EE018", MlsFailureCode.SessionExpired, true),

    /** `register_mls_device`: this account/device/key-version identity is already taken. */
    RegisterIdentityConflict("register_mls_device", "EE021", MlsFailureCode.AlreadyExists, false),

    /**
     * `register_mls_device`: this account already opened as many new device identities as its current window
     * allows (P02-036). Not retryable, and the distinction from [CommitWriteQuotaExceeded] is the window: a
     * one-minute budget can be outlasted by a resume, a 24-hour ceiling cannot, and pairing is a person's action
     * — the honest advice is "try again later", not "spend another attempt now". The refusal also created no row
     * and cost no challenge (measured in `tools/p02-036-tests/`), so trying again *later* needs no new work beyond
     * a fresh challenge if the old one aged out.
     */
    RegisterQuotaExceeded(
        "register_mls_device",
        "EE032",
        MlsFailureCode.DeviceRegistrationQuotaExceeded,
        false,
    ),

    /**
     * `register_mls_device`: this device has already replaced its own key as many times as its current window
     * allows (P02-037). Shares the ceiling's non-retryability with [RegisterQuotaExceeded] but not its meaning:
     * the account having too many devices and one device churning keys are different owner actions, and the
     * second one usually means a client bug or a leaked session rather than a person pairing hardware. Not
     * retryable for the same window reason, and a refused rotation cost nothing (no row, no ledger append, no
     * consumed challenge — measured in `tools/p02-037-tests/`).
     */
    RegisterKeyUpdateQuotaExceeded(
        "register_mls_device",
        "EE033",
        MlsFailureCode.KeyUpdateQuotaExceeded,
        false,
    ),

    /** `request_mls_device_challenge`: no session. */
    ChallengeUnauthenticated("request_mls_device_challenge", "EE401", MlsFailureCode.SessionExpired, true),

    /** `request_mls_device_challenge`: malformed device id. */
    ChallengeDeviceIdInvalid("request_mls_device_challenge", "EE015", MlsFailureCode.InvalidInput, false),

    /** `revoke_mls_device`: no session. */
    RevokeUnauthenticated("revoke_mls_device", "EE401", MlsFailureCode.SessionExpired, true),

    /** `revoke_mls_device`: no pending or active row to revoke for that device and version. */
    RevokeDeviceNotFound("revoke_mls_device", "EE022", MlsFailureCode.CredentialUnavailable, false),

    /** `claim_mls_key_package`: no session. */
    ClaimUnauthenticated("claim_mls_key_package", "EE401", MlsFailureCode.SessionExpired, true),

    /**
     * `claim_mls_key_package`: refused by the drain floor (P03-023) — the target device is at or below ADR
     * 0078 §1's low-stock threshold, so this caller may not take another package from it. Permanent for the
     * pass: the remedy is the peer's own replenishment, and a claimer that retried here would be doing the
     * very draining the floor exists to stop.
     */
    ClaimQuotaExceeded("claim_mls_key_package", "EE027", MlsFailureCode.KeyPackageQuotaExceeded, false),

    /**
     * `claim_mls_key_package`: already consumed, or outside its lifetime. Retryable because the answer differs
     * per package — the mailbox may hold another one — while the package in hand is gone for good.
     */
    ClaimPackageUnavailable("claim_mls_key_package", "EE024", MlsFailureCode.KeyPackageUnavailable, true),

    /** `get_mls_key_packages`: no session. */
    ReadUnauthenticated("get_mls_key_packages", "EE401", MlsFailureCode.SessionExpired, true),

    /** `get_mls_key_packages`: conversation missing, not a group, or MLS not enabled on it. */
    ReadConversationGone("get_mls_key_packages", "EE007", MlsFailureCode.GroupUnavailable, true),

    /** `get_mls_key_package_stock`: malformed device id. Nothing a retry can fix. */
    ReadInputInvalid("get_mls_key_package_stock", "EE023", MlsFailureCode.InvalidInput, false),

    /** `get_mls_key_package_stock`: no session. */
    ReadStockUnauthenticated("get_mls_key_package_stock", "EE401", MlsFailureCode.SessionExpired, true),

    /** `accept_mls_group_commit`: no session. */
    AcceptUnauthenticated("accept_mls_group_commit", "EE401", MlsFailureCode.SessionExpired, true),

    /** `accept_mls_group_commit`: the commit or a listed package is malformed. */
    AcceptCommitInvalid("accept_mls_group_commit", "EM016", MlsFailureCode.MessageInvalid, false),

    /** `accept_mls_group_commit`: the group id does not match the ledger row. */
    AcceptWrongGroup("accept_mls_group_commit", "EM017", MlsFailureCode.WrongGroup, false),

    /** `accept_mls_group_commit`: the DS recomputed a different hash than the caller claimed. */
    AcceptHashMismatch("accept_mls_group_commit", "EM018", MlsFailureCode.ConfirmationUnknown, false),

    /**
     * `accept_mls_group_commit`: another committer advanced the same epoch first. Retryable in the sense that
     * matters — the group is recoverable — but not by resending this commit: the caller must catch up from
     * `mls_group_commit_events` and build a fresh commit on the new epoch.
     */
    AcceptCommitConflict("accept_mls_group_commit", "EM019", MlsFailureCode.ForkSuspected, true),

    /**
     * `commit_mls_message`: the sender is behind the ledger. Same recovery as a commit conflict, reached by a
     * different RPC, and the reason this entry exists: without it an ordinary encrypted send stays
     * unclassified, which reads the same as a transport hiccup.
     */
    CommitEpochConflict("commit_mls_message", "EM020", MlsFailureCode.StaleEpoch, true),

    /**
     * `commit_mls_message`: this conversation's one-minute write budget is spent (P03-055). Retryable because the
     * window reopens on its own — unlike the KeyPackage ceilings, where a refusal means stock is gone and a retry
     * would only spend another claim.
     */
    CommitWriteQuotaExceeded("commit_mls_message", "EE028", MlsFailureCode.ConversationWriteQuotaExceeded, true),

    /**
     * `get_mls_group_commit_events`: the page size sent was outside 1..max_page. Non-retryable on purpose —
     * every other refusal here is retryable or terminal because the *server* knows something the client does not,
     * while this one says the client sent a request it should never build (P03-049).
     */
    GroupCommitPageInvalid("get_mls_group_commit_events", "EE029", MlsFailureCode.GroupCommitPageInvalid, false),

    /**
     * `accept_mls_group_commit`: the conversation row is gone or no longer MLS-enabled. Named apart from a
     * missing group state, because nothing local can repair it — and `claim_mls_key_package` does *not* raise
     * this code, which is why the entry is keyed to the commit path rather than shared.
     */
    AcceptConversationGone("accept_mls_group_commit", "EE007", MlsFailureCode.GroupUnavailable, false),

    /** `accept_mls_group_commit`: a recipient device is no longer active, so its package must not be added. */
    AcceptDeviceNotActive("accept_mls_group_commit", "EE025", MlsFailureCode.CredentialUnavailable, false),

    /** `acknowledge_mls_group_commit`: this device was retired between the commit and its acknowledgement. */
    AckDeviceNotActive("acknowledge_mls_group_commit", "EE025", MlsFailureCode.CredentialUnavailable, false),

    /** `accept_mls_group_commit`: this sender is behind the DS epoch cursor — catch-up then retry. */
    AcceptEpochConflict("accept_mls_group_commit", "EM020", MlsFailureCode.StaleEpoch, true),

    /** `accept_mls_group_commit`: one of the listed packages was consumed by a concurrent commit. */
    AcceptPackageUnavailable("accept_mls_group_commit", "EE024", MlsFailureCode.KeyPackageUnavailable, true),

    /** `accept_mls_group_commit`: ADR 0078 §1's 150-leaf ceiling. Needs members to leave, not a retry. */
    AcceptLeafLimit("accept_mls_group_commit", "EM024", MlsFailureCode.GroupLeafLimitExceeded, false),

    /**
     * Anything the classifier could not attribute to a named refusal: transport trouble, an unmapped code, or a
     * local pre-check. Treated as retryable because that is the safe default for uncertainty — a permanent
     * answer here would drop work that a later attempt can finish.
     */
    Unclassified("", "", MlsFailureCode.RemoteRefused, true)
    ;

    companion object {

        /** Core mapping, keyed so a caller can pass the function it invoked. Testable without a live exception. */
        fun classify(rpc: String, sqlState: String?): MlsRemoteRejection =
            if (sqlState == null) {
                Unclassified
            } else {
                entries.firstOrNull { it.rpc == rpc && it.sqlState == sqlState } ?: Unclassified
            }

        /** Maps a real PostgREST failure; non-domain failures (network, 5xx) stay [Unclassified]. */
        fun fromThrowable(rpc: String, throwable: Throwable): MlsRemoteRejection =
            when (val failure = throwable.toRemoteFailure()) {
                is RemoteFailure.Domain -> classify(rpc, failure.code)
                else -> Unclassified
            }
    }
}

/**
 * One KeyPackage publication attempt, typed. The flat `AppResult<Unit, String>` the directory source has
 * always returned cannot express this: its error is prose for a log line, and every refusal — an expired
 * session, a consumed package, an unreadable suite — arrived identical.
 */
internal sealed interface MlsRpcAttempt {

    /** The DS accepted the package; it is now in the device's mailbox. */
    data object Accepted : MlsRpcAttempt

    /**
     * The DS refused it. [rejection] says which, and whether the sender's own state is the problem
     * (`retryable = false`, needs an owner or a re-registration) or the moment is (retry later).
     */
    data class Rejection(val rejection: MlsRemoteRejection) : MlsRpcAttempt

    /**
     * A refusal decided before any request went out — no live device row, nothing provisioned, a fingerprint
     * that disagrees with the directory. Typed as well, because a local impossibility must not be retried more
     * readily than a permanent remote one; `retryable` is the same question asked of a different cause.
     */
    data class BlockedLocally(val code: MlsFailureCode, val retryable: Boolean) : MlsRpcAttempt

    /** The publication ended in a refusal the caller cannot fix by trying again. */
    val permanent: Boolean
        get() = when (this) {
            Accepted -> false
            is Rejection -> !rejection.retryable
            is BlockedLocally -> !retryable
        }

    /** The local diagnostic code for a refusal, `remote_refused` when nothing more is known. */
    val refusalCode: MlsFailureCode
        get() = when (this) {
            Accepted -> MlsFailureCode.UnexpectedFailure
            is Rejection -> rejection.code
            is BlockedLocally -> code
        }
}

/** Whether the RPC accepted what was sent — the only question the send path asks. */
internal val MlsRpcAttempt.accepted: Boolean
    get() = this is MlsRpcAttempt.Accepted

/**
 * One replenishment pass: how many publications were accepted, and the refusal that ended it (none when the
 * pass simply reached the target). Both halves are needed because `published = 0` reads identically for "the
 * network has not come back" and "this device will never be approved" unless the refusal says which.
 */
internal data class MlsKeyPackageTopUp(
    val published: Int,
    val refusal: MlsRpcAttempt?,
) {
    /** `true` when another pass would repeat the same answer, so a caller should stop and say why. */
    val permanent: Boolean
        get() = refusal?.permanent == true

    val refusalCode: MlsFailureCode
        get() = refusal?.refusalCode ?: MlsFailureCode.ProviderUnavailable
}
