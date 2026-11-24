@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.device.MlsDeviceDirectorySource
import com.metoly.metochat.core.data.device.MlsGroupCommitEvent
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.data.user.DeviceIdentity
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatform

/**
 * Debug-build-only P04-063 fixture driver. It creates one accepted Add candidate, deliberately
 * discards its local staged state, then accepts a same-prior-epoch self-update which explicitly
 * supersedes it. The losing event contains a real OpenMLS Welcome addressed to the selected test
 * device. This intentionally creates a disposable fork in the server log; never use a production
 * conversation.
 *
 * The ordinary coordinator deliberately does not originate superseding commits (P04-064). This
 * fixture does not change that production path: it calls the authenticated existing RPC directly
 * and is reachable only through the app's debug-only probe Activity. It is guarded at runtime too.
 */
public object MlsP04WelcomeRaceProbe {

    /**
     * Creates the losing event and returns its DS sequence. The sender's group must be fresh and at
     * epoch zero; the target must be the only intended test recipient for this disposable group.
     */
    public suspend fun createLosingWelcome(
        conversationId: String,
        recipientDeviceId: String,
    ): String = withContext(Dispatchers.IO) {
        requireDebuggable()
        requireSafe(conversationId, "conversation id")
        requireSafe(recipientDeviceId, "recipient device id")

        val koin = KoinPlatform.getKoin()
        val source = koin.get<MlsDeviceDirectorySource>()
        val native = koin.get<MlsNativeOutgoingAdapter>()
        val owner = koin.get<LocalDataOwner>()
        val identity = koin.get<DeviceIdentity>()
        val accountId = owner.userId.value?.takeIf(String::isNotBlank)
            ?: error("owner unavailable")
        val senderDeviceId = identity.deviceInfo().deviceId.takeIf(String::isNotBlank)
            ?: error("device identity unavailable")
        check(senderDeviceId != recipientDeviceId) { "sender cannot be the recipient" }

        val groupIdText = source.loadOrCreateGroupId(conversationId).requireSuccess("group id")
        val priorEvents = source.loadGroupCommitEventPage(conversationId, afterEpoch = 0L, afterSequence = 0L)
            .requireSuccess("initial event page")
        check(priorEvents.isEmpty()) { "fixture requires a conversation with no prior MLS Commit events" }
        val groupId = Base64.Default.decode(groupIdText)
        try {
            val existingEpoch = when (val state = currentEpoch(native, accountId, senderDeviceId, groupId)) {
                is MlsNativeGroupEpoch.Present -> state.value
                MlsNativeGroupEpoch.Missing -> null
                MlsNativeGroupEpoch.Unavailable -> error("native group state unavailable")
            }
            check(existingEpoch == null || existingEpoch == 0L) {
                "fixture requires a fresh epoch-zero group"
            }

            // Persist only an empty epoch-zero bootstrap. The accepted losing Add below is never
            // flushed locally, which lets the follow-up candidate be prepared from the same epoch.
            val bootstrap = native.ensureGroup(accountId, senderDeviceId, groupId, emptyList())
                ?: error("could not initialize empty epoch-zero test group")
            try {
                check(
                    bootstrap.epoch == 0L && bootstrap.operationId.isBlank() &&
                        bootstrap.commit.isEmpty() && bootstrap.welcomes.isEmpty(),
                ) { "unexpected non-empty group bootstrap" }
            } finally {
                bootstrap.clear()
            }

            val packageRows = source.loadKeyPackages(conversationId).requireSuccess("KeyPackage mailbox")
            val targetPackage = packageRows.firstOrNull { it.deviceId == recipientDeviceId }
                ?: error("recipient has no active unclaimed KeyPackage in this conversation")
            val packageBytes = Base64.Default.decode(targetPackage.keyPackage)
            val prepared = native.ensureGroup(accountId, senderDeviceId, groupId, listOf(packageBytes))
                ?: error("native Add preparation failed")
            try {
                check(
                    prepared.kind == MlsNativeGroupLifecycle.Kind.CreatedOrChanged &&
                        prepared.epoch == 1L && prepared.operationId.isNotBlank() &&
                        prepared.commit.isNotEmpty() && prepared.commitHash.size == 32 &&
                        prepared.welcomes.size == 1 && prepared.selectedKeyPackages.size == 1,
                ) { "native Add candidate did not match the expected fixture shape" }

                val commitHash = prepared.commitHash.toLowerHex()
                val receipt = source.acceptGroupCommit(
                    conversationId = conversationId,
                    groupId = groupIdText,
                    epoch = prepared.epoch,
                    commit = Base64.Default.encode(prepared.commit),
                    commitHash = commitHash,
                    welcome = Base64.Default.encode(prepared.welcomes.single()),
                    senderDeviceId = senderDeviceId,
                    keyPackages = prepared.selectedKeyPackages.map { Base64.Default.encode(it) },
                    claimedPriorEpoch = 0,
                ).requireSuccess("losing candidate acceptance")
                check(
                    receipt.groupId == groupIdText && receipt.epoch == 1L &&
                        receipt.claimedPriorEpoch == 0L && receipt.commitSeq > 0L &&
                        receipt.supersedesSeq == null && receipt.commitHash.equals(commitHash, true),
                ) { "losing candidate receipt did not match the staged native candidate" }

                // Deliberate test-only split: this is the race fixture. Production never discards
                // a local operation after server acceptance.
                check(native.discardGroup(prepared.operationId)) {
                    "could not discard local losing candidate after accepted test fixture"
                }
                val afterDiscard = currentEpoch(native, accountId, senderDeviceId, groupId)
                check(afterDiscard == MlsNativeGroupEpoch.Present(0L)) {
                    "losing candidate unexpectedly changed the local group epoch"
                }
                "LOSER_ACCEPTED;seq=${receipt.commitSeq};epoch=${receipt.epoch};local_epoch=0;welcome=present"
            } finally {
                prepared.clear()
            }
        } finally {
            groupId.fill(0)
        }
    }

    /** Accepts a native self-update from the unchanged epoch and links it to the losing sequence. */
    public suspend fun supersedeLosingWelcome(
        conversationId: String,
        losingSequence: Long,
    ): String = withContext(Dispatchers.IO) {
        requireDebuggable()
        requireSafe(conversationId, "conversation id")
        require(losingSequence > 0L) { "invalid losing sequence" }

        val koin = KoinPlatform.getKoin()
        val source = koin.get<MlsDeviceDirectorySource>()
        val native = koin.get<MlsNativeOutgoingAdapter>()
        val owner = koin.get<LocalDataOwner>()
        val identity = koin.get<DeviceIdentity>()
        val accountId = owner.userId.value?.takeIf(String::isNotBlank)
            ?: error("owner unavailable")
        val senderDeviceId = identity.deviceInfo().deviceId.takeIf(String::isNotBlank)
            ?: error("device identity unavailable")
        val groupIdText = source.loadOrCreateGroupId(conversationId).requireSuccess("group id")
        val groupId = Base64.Default.decode(groupIdText)

        try {
            val oldEvent = findEvent(source, conversationId, losingSequence)
            check(
                oldEvent.groupId == groupIdText && oldEvent.claimedPriorEpoch == 0L &&
                    oldEvent.supersedesSeq == null && oldEvent.supersededBySeq == null &&
                    oldEvent.welcome.isNotBlank(),
            ) { "losing event is not the expected unmarked epoch-zero Welcome candidate" }
            check(currentEpoch(native, accountId, senderDeviceId, groupId) == MlsNativeGroupEpoch.Present(0L)) {
                "sender no longer holds the losing candidate's prior epoch"
            }

            val prepared = native.selfUpdateGroup(accountId, senderDeviceId, groupId)
                ?: error("native superseding self-update preparation failed")
            try {
                check(
                    prepared.kind == MlsNativeGroupLifecycle.Kind.SelfUpdated &&
                        prepared.epoch == 1L && prepared.operationId.isNotBlank() &&
                        prepared.commit.isNotEmpty() && prepared.commitHash.size == 32 &&
                        prepared.welcomes.isEmpty() && prepared.selectedKeyPackages.isEmpty(),
                ) { "native self-update did not match the superseding fixture shape" }

                val commitHash = prepared.commitHash.toLowerHex()
                val receipt = source.acceptGroupCommit(
                    conversationId = conversationId,
                    groupId = groupIdText,
                    epoch = prepared.epoch,
                    commit = Base64.Default.encode(prepared.commit),
                    commitHash = commitHash,
                    welcome = "",
                    senderDeviceId = senderDeviceId,
                    keyPackages = emptyList(),
                    claimedPriorEpoch = 0,
                    supersedesSeq = losingSequence,
                ).requireSuccess("superseding candidate acceptance")
                check(
                    receipt.groupId == groupIdText && receipt.epoch == 1L &&
                        receipt.claimedPriorEpoch == 0L && receipt.commitSeq > losingSequence &&
                        receipt.supersedesSeq == losingSequence && receipt.commitHash.equals(commitHash, true),
                ) { "superseding candidate receipt did not match the requested relationship" }
                check(native.commitGroup(prepared.operationId, receipt.epoch, prepared.commitHash.copyOf())) {
                    "accepted superseding self-update could not be flushed locally"
                }

                val confirmedOld = findEvent(source, conversationId, losingSequence)
                val confirmedWinner = findEvent(source, conversationId, receipt.commitSeq)
                check(confirmedOld.supersededBySeq == receipt.commitSeq) {
                    "live event reader did not mark the losing event as superseded"
                }
                check(confirmedWinner.supersedesSeq == losingSequence) {
                    "live event reader did not return the winning supersede pointer"
                }
                "SUPERSEDED;old_seq=$losingSequence;winner_seq=${receipt.commitSeq};server_marker=true;sender_epoch=1"
            } finally {
                prepared.clear()
            }
        } finally {
            groupId.fill(0)
        }
    }

    /** Exercises the device's pre-decode guard, durable stale-receipt deletion, and real catch-up. */
    public suspend fun verifyRecipientDoesNotJoin(
        conversationId: String,
        losingSequence: Long,
    ): String = withContext(Dispatchers.IO) {
        requireDebuggable()
        requireSafe(conversationId, "conversation id")
        require(losingSequence > 0L) { "invalid losing sequence" }

        val koin = KoinPlatform.getKoin()
        val source = koin.get<MlsDeviceDirectorySource>()
        val acknowledgements = koin.get<MlsWelcomeAcknowledgementStore>()
        val coordinator = koin.get<MlsDeviceLifecycleCoordinator>()
        val native = koin.get<MlsNativeOutgoingAdapter>()
        val owner = koin.get<LocalDataOwner>()
        val identity = koin.get<DeviceIdentity>()
        val accountId = owner.userId.value?.takeIf(String::isNotBlank)
            ?: error("owner unavailable")
        val deviceId = identity.deviceInfo().deviceId.takeIf(String::isNotBlank)
            ?: error("device identity unavailable")
        val groupIdText = source.loadOrCreateGroupId(conversationId).requireSuccess("group id")
        val groupId = Base64.Default.decode(groupIdText)

        try {
            val losing = findEvent(source, conversationId, losingSequence)
            val winnerSequence = losing.supersededBySeq
                ?: error("server has not marked the losing event superseded")
            check(losing.recipientDeviceIds.contains(deviceId)) {
                "this device is not the losing Welcome's recipient"
            }
            check(losing.welcome.isNotBlank()) { "reader did not return the recipient Welcome" }
            check(currentEpoch(native, accountId, deviceId, groupId) == MlsNativeGroupEpoch.Missing) {
                "recipient already has local MLS state; use a fresh disposable test installation"
            }

            // A hostile malformed encoding is passed through the exact production entry point. A
            // true result plus an absent local group demonstrates the superseded guard returned
            // before base64/native join; the real accepted row is checked again by catch-up below.
            val malformed = losing.copy(commit = "not-base64!", welcome = "not-base64!")
            check(coordinator.joinAcceptedEvent(conversationId, malformed)) {
                "the production Welcome path did not safely skip the malformed superseded event"
            }
            check(currentEpoch(native, accountId, deviceId, groupId) == MlsNativeGroupEpoch.Missing) {
                "pre-decode skip unexpectedly initialized a local group"
            }

            val staged = MlsWelcomeAcknowledgement(
                conversationId = conversationId,
                receiptId = losing.receiptId,
                groupId = losing.groupId,
                epoch = losing.epoch,
                commitHash = losing.commitHash,
                deviceId = deviceId,
            )
            val enqueued = acknowledgements.enqueue(staged)
            check(
                enqueued == MlsWelcomeAcknowledgementMutation.Applied ||
                    enqueued == MlsWelcomeAcknowledgementMutation.AlreadyExists,
            ) { "could not stage the test-only stale Welcome receipt" }

            check(coordinator.synchronizeAcceptedEvents(conversationId)) {
                "production catch-up refused or failed while examining the superseded history"
            }
            val pendingAfter = when (val pending = acknowledgements.pending()) {
                MlsWelcomeAcknowledgementPending.Unavailable -> error("receipt queue unavailable after catch-up")
                is MlsWelcomeAcknowledgementPending.Available -> pending.entries
            }
            check(pendingAfter.none { it.receiptId == losing.receiptId && it.deviceId == deviceId }) {
                "stale staged Welcome receipt remains after catch-up"
            }
            check(currentEpoch(native, accountId, deviceId, groupId) == MlsNativeGroupEpoch.Missing) {
                "catch-up initialized a local group from the superseded Welcome"
            }
            check(findEvent(source, conversationId, winnerSequence).supersedesSeq == losingSequence) {
                "live winner event no longer links to the losing candidate"
            }
            "RECIPIENT_PASS;loser_skipped_before_decode=true;stale_receipt_deleted=true;catch_up=true;native_group=missing"
        } finally {
            groupId.fill(0)
        }
    }

    private suspend fun findEvent(
        source: MlsDeviceDirectorySource,
        conversationId: String,
        sequence: Long,
    ): MlsGroupCommitEvent {
        var afterSequence = 0L
        while (true) {
            val page = source.loadGroupCommitEventPage(
                conversationId = conversationId,
                afterEpoch = 0L,
                afterSequence = afterSequence,
            ).requireSuccess("group Commit event page")
            if (page.isEmpty()) error("event sequence $sequence not found")
            var cursor = afterSequence
            for (event in page) {
                check(event.commitSeq > cursor) { "event sequence cursor did not advance" }
                cursor = event.commitSeq
                if (event.commitSeq == sequence) return event
            }
            check(cursor > afterSequence) { "event sequence page stalled" }
            afterSequence = cursor
        }
    }

    private fun <T> AppResult<T, String>.requireSuccess(label: String): T = when (this) {
        is AppResult.Success -> data
        is AppResult.Failure -> error("$label failed")
    }

    private suspend fun currentEpoch(
        native: MlsNativeOutgoingAdapter,
        accountId: String,
        deviceId: String,
        groupId: ByteArray,
    ): MlsNativeGroupEpoch = native.currentGroupEpoch(accountId, deviceId, groupId.copyOf())

    private fun requireDebuggable() {
        val context = KoinPlatform.getKoin().get<android.content.Context>()
        check(context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            "P04-063 race probe is debug-build only"
        }
    }

    private fun requireSafe(value: String, label: String) {
        require(value.isNotBlank() && value.length <= 128 && value.none { it == '\n' || it == '\r' }) {
            "invalid $label"
        }
    }

    private fun ByteArray.toLowerHex(): String = joinToString("") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }
}
