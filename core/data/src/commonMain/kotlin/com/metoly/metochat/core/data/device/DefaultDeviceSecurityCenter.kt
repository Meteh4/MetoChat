@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.e2ee.MlsForkSuspicionStore
import com.metoly.metochat.core.data.e2ee.MlsGroupStateDeletionCoordinator
import com.metoly.metochat.core.data.e2ee.MlsSelfUpdateRequest
import com.metoly.metochat.core.data.e2ee.MlsRemoteRejection
import com.metoly.metochat.core.data.e2ee.MlsRpcAttempt
import com.metoly.metochat.core.data.e2ee.accepted
import com.metoly.metochat.core.domain.device.DeviceRevokeOutcome
import com.metoly.metochat.core.domain.device.DeviceSecurityCenter
import com.metoly.metochat.core.domain.device.DeviceSecurityNotice
import com.metoly.metochat.core.domain.device.DeviceSecurityRow
import com.metoly.metochat.core.domain.device.DeviceSecuritySnapshot

/**
 * The one place a screen asks "what are my devices, and is anything waiting for me" (P02-019/022/023).
 *
 * It composes the three models written for these boxes — the directory read, the checkpoint ledger and the notice queue — and returns **one** snapshot. The reason it is
 * one class rather than three calls from the view model is ordering: the ledger must observe a directory answer before the notices can be computed from it, and a caller
 * that ran those in the wrong order would see a notice-free list for a device whose key just changed.
 */
internal class DefaultDeviceSecurityCenter(
    private val source: MlsDeviceDirectorySource,
    private val repository: KeyHistoryRepository,
    private val accountId: () -> String?,
    private val currentDeviceId: suspend () -> String?,
    private val groupStateDeletion: MlsGroupStateDeletionCoordinator? = null,
    private val selfUpdateRequest: MlsSelfUpdateRequest? = null,
    private val forkSuspicions: MlsForkSuspicionStore? = null,
) : DeviceSecurityCenter {

    private val notices = KeyChangeNoticeQueue(repository.ledger)

    override suspend fun load(): DeviceSecuritySnapshot {
        val account = accountId()
            ?: return DeviceSecuritySnapshot(rows = emptyList(), notices = emptyList(), failureMessage = "No signed-in account")
        val directory = source.loadDirectory(account)
        val entries = when (directory) {
            is AppResult.Success -> directory.data
            is AppResult.Failure -> {
                val forks = forkStatus(suspendRunCatching { currentDeviceId() }.getOrNull())
                return DeviceSecuritySnapshot(
                    rows = emptyList(),
                    notices = emptyList(),
                    failureMessage = directory.error,
                    forkSuspectedConversations = forks.first,
                    forkStatusUnavailable = forks.second,
                )
            }
        }

        // Which devices this installation already knew about *before* this read. Captured first, because observation is what makes a device "known" — and the moment a
        // device stops being a first contact is the moment somebody learns about it, not the moment the row is rendered.
        val previouslyKnown = repository.ledger.accepted.value.keys.toSet()
        // Resolve installation identity before mutating the ledger: a platform-preferences failure must not turn an unseen key into a pin with no first-contact frame.
        val current = currentDeviceId()
        val currentEntry = current?.let { id -> entries.firstOrNull { it.binding.deviceId == id } }
        val alreadyRevoked = current?.let { groupStateDeletion?.isDeviceRevoked(it) == true } == true
        if (current != null && (currentEntry?.lifecycle == DeviceLifecycle.Revoked || alreadyRevoked)) {
            groupStateDeletion?.revokeDevice(current)
        }
        // Once this installation has observed its own revocation, a stale active directory row is
        // not allowed to re-enable it. A new registration uses a new device identity; this marker
        // is never cleared by an ordinary directory refresh.
        val guardedEntries = if (current != null && (currentEntry?.lifecycle == DeviceLifecycle.Revoked || alreadyRevoked)) {
            entries.map { entry ->
                if (entry.binding.deviceId == current) entry.copy(lifecycle = DeviceLifecycle.Revoked) else entry
            }
        } else {
            entries
        }

        // Observation happens here, in directory order, before any notice is read: the queue's answer must reflect this read, not the previous one.
        guardedEntries.forEach { entry ->
            val record = DeviceKeyRecord(
                accountId = account,
                deviceId = entry.binding.deviceId,
                keyVersion = entry.version,
                signingKeyFingerprint = entry.binding.signingKeyFingerprint,
            )
            // The repository persists the first pinned checkpoint; the queue adds the human-review state without bypassing that persistence boundary.
            notices.observe(record, repository.observe(record))
        }

        val rows = DeviceListModel.build(
            entries = guardedEntries,
            currentDevice = current?.let { id ->
                guardedEntries.firstOrNull { it.binding.deviceId == id }?.binding
            },
            ledger = repository.ledger,
            accountId = account,
        ).map { listRow ->
            // First contact is an event, not a standing state: the device is announced as "first contact" on the read that discovered it, and reads as plain
            // "unverified" from then on. A row that said "first contact" forever would make the phrase meaningless, and one that skipped it would let the first
            // sighting look like a state the person had already considered.
            val discoveredNow = KeyHistoryLedger.key(account, listRow.deviceId) !in previouslyKnown
            DeviceSecurityRow(
                deviceId = listRow.deviceId,
                isCurrentDevice = listRow.isCurrentDevice,
                keyVersion = listRow.keyVersion,
                signingKeyFingerprint = listRow.signingKeyFingerprint,
                assuranceLabelKey = if (discoveredNow) {
                    ChatSecurityPresenter.firstContactBanner().labelKey
                } else {
                    listRow.banner.labelKey
                },
                maySendSensitive = listRow.banner.maySendSensitive && listRow.standing == DeviceStanding.Active,
                canReceive = listRow.standing == DeviceStanding.Active,
                // The client's eligibility predicate is the server's WHERE clause, spelled out (lifecycle in
                // ('pending_approval','active')) and narrowed by the current device. Widen it and the button
                // offers a refusal; narrow it and a legitimate revoke becomes unreachable. See tools/verify-mls-revoke-claims.py.
                canBeRevoked = !listRow.isCurrentDevice &&
                    (listRow.standing == DeviceStanding.Active || listRow.standing == DeviceStanding.AwaitingApproval),
                lifecycleLabel = listRow.lifecycle.name,
                isVerified = listRow.isVerified,
            )
        }

        val forks = forkStatus(current)
        return DeviceSecuritySnapshot(
            rows = rows,
            notices = notices.pending().map(::toNotice),
            forkSuspectedConversations = forks.first,
            forkStatusUnavailable = forks.second,
        )
    }

    /**
     * Fork verdicts are local state, read independently of the directory so they stay visible when
     * the directory read fails. Returns the suspected count and whether the record was unreadable.
     */
    private suspend fun forkStatus(current: String?): Pair<Int, Boolean> {
        val store = forkSuspicions ?: return 0 to false
        val suspicions = current?.let { device -> suspendRunCatching { store.suspicions(device) }.getOrNull() }
        return (suspicions?.size ?: 0) to (suspicions == null)
    }

    override suspend fun requestImmediateMlsSelfUpdateForJoinedGroups(): Boolean =
        selfUpdateRequest?.requestImmediateForJoinedGroups() ?: false

    override suspend fun recoverRejectedMlsCommitsForJoinedGroups() =
        selfUpdateRequest?.recoverRejectedForJoinedGroups()
            ?: com.metoly.metochat.core.domain.device.MlsCommitRecoverySummary(available = false, refused = 1)

    override suspend fun approve(deviceId: String, keyVersion: Int, signingKeyFingerprint: String): Boolean =
        run {
            val account = accountId() ?: return false
            val approved = notices.approve(
                accountId = account,
                deviceId = deviceId,
                version = keyVersion,
                reviewedFingerprint = signingKeyFingerprint,
            )
            // KeyChangeNoticeQueue protects the exact displayed fingerprint, while the repository is the persistence boundary. Both are necessary: a review that only
            // survives until this process exits is not a verification decision.
            if (approved) repository.approve(account, deviceId, keyVersion, signingKeyFingerprint)
            approved
        }

    override suspend fun revoke(deviceId: String, keyVersion: Int): DeviceRevokeOutcome {
        // The self-scope is the server's, not ours: `revoke_mls_device` matches `user_id = auth.uid()`, so a
        // device id belonging to another account answers exactly like a stale row. Re-implementing that check
        // locally would only add a way to get it wrong.
        if (accountId() == null) return DeviceRevokeOutcome.NotAuthenticated
        val attempt = source.revokeDeviceAttempt(deviceId = deviceId, keyVersion = keyVersion)
        if (attempt.accepted) return DeviceRevokeOutcome.Retired
        return when ((attempt as? MlsRpcAttempt.Rejection)?.rejection) {
            MlsRemoteRejection.RevokeDeviceNotFound -> DeviceRevokeOutcome.NotEligible
            MlsRemoteRejection.RevokeUnauthenticated -> DeviceRevokeOutcome.NotAuthenticated
            // Unclassified and any future code: an answer we cannot read is not an answer that said no.
            else -> DeviceRevokeOutcome.Unavailable
        }
    }

    private fun toNotice(notice: KeyChangeNotice) = DeviceSecurityNotice(
        deviceId = notice.deviceId,
        keyVersion = notice.presentedVersion,
        signingKeyFingerprint = notice.presentedFingerprint,
        isAlarm = notice.isAlarm,
    )
}
