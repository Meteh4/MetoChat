package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.network.e2ee.MlsEpochCommitRemoteDataSource
import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import kotlin.time.Instant
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Foreground/reconnect catch-up for a newly added installation. No ACK precedes an
 * authenticated, durable OpenMLS successor join; no server receipt confers send verification. */
internal class MlsEpochWelcomeReceiver(
    private val remote: MlsEpochCommitRemoteDataSource,
    private val native: MlsNativeEpochWelcomeStore,
    private val owner: LocalDataOwner,
) {
    suspend fun synchronize(ownerId: String, deviceId: String): Boolean {
        if (owner.userId.value != ownerId || deviceId.isBlank()) return false
        // A lost server response is retried from the native SQLCipher inbox, even if the row has
        // fallen off the current paginated server page. Each native query reopens the MLS group.
        for (receipt in native.unacknowledgedEpochWelcomes(ownerId)) {
            if (!ack(ownerId, deviceId, receipt)) return false
        }
        var beforeTime: Instant? = null
        var beforeId: String? = null
        do {
            currentCoroutineContext().ensureActive()
            if (owner.userId.value != ownerId) return false
            val page = remote.welcomeInbox(deviceId, beforeTime, beforeId, 50)
            if (owner.userId.value != ownerId || page.size > 50) return false
            var previousTime = beforeTime
            var previousId = beforeId
            for (row in page) {
                if (previousTime != null && (row.createdAt > previousTime ||
                    row.createdAt == previousTime && row.commitId >= previousId.orEmpty())) return false
                previousTime = row.createdAt
                previousId = row.commitId
                if (!valid(row, ownerId, deviceId) || owner.userId.value != ownerId ||
                    !native.acceptEpochWelcome(ownerId, deviceId, row) ||
                    owner.userId.value != ownerId
                ) return false
                val receipt = MlsRotationReceipt(row.conversationId, row.commitId)
                // Exact stored replays are not ACKed again every 15 seconds. A crash after a
                // server ACK but before the local marker is handled by the pending-receipt path.
                if (receipt in native.unacknowledgedEpochWelcomes(ownerId) &&
                    !ack(ownerId, deviceId, receipt)) return false
            }
            if (page.size < 50) return owner.userId.value == ownerId
            val last = page.last()
            if (last.createdAt == beforeTime && last.commitId == beforeId) return false
            beforeTime = last.createdAt
            beforeId = last.commitId
        } while (true)
    }

    private suspend fun ack(ownerId: String, deviceId: String, receipt: MlsRotationReceipt): Boolean {
        if (owner.userId.value != ownerId ||
            !remote.acknowledgeWelcome(receipt.conversationId, receipt.commitId, deviceId) ||
            owner.userId.value != ownerId) return false
        native.markEpochWelcomeAcknowledged(ownerId, receipt)
        return owner.userId.value == ownerId
    }

    private fun valid(row: MlsEpochWelcomeDto, ownerId: String, deviceId: String): Boolean {
        if (row.commitId.isBlank() || row.conversationId.isBlank() || row.groupId.isBlank() ||
            row.packageRef.isBlank() || row.welcomeWire.isBlank() || row.deliveryOrder <= 0 ||
            row.fromEpoch < 1 || row.toEpoch != row.fromEpoch + 1 ||
            row.toMembershipRevision < row.fromMembershipRevision || row.wireVersion != 1 ||
            row.fromRoster.size !in 2..256 || row.toRoster.size !in 2..256 ||
            row.toRoster.count { it.userId == ownerId && it.deviceId == deviceId } != 1 ||
            row.fromRoster.any { it.userId == ownerId && it.deviceId == deviceId }
        ) return false
        val sender = row.fromRoster.singleOrNull {
            it.userId == row.senderId && it.deviceId == row.senderDeviceId
        } ?: return false
        return row.toRoster.any { it.userId == sender.userId && it.deviceId == sender.deviceId &&
            it.signatureKey == sender.signatureKey } &&
            row.toRoster.any { added -> row.fromRoster.none { previous ->
                previous.userId == added.userId && previous.deviceId == added.deviceId
            } }
    }
}
