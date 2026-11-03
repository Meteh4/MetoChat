package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsGroupExitBoundaryDto

/** Successor Welcome joins a new installation or one that was actually removed and re-invited.
 * A server receipt is not a signed MLS proof or independent identity verification. */
internal interface MlsNativeEpochWelcomeStore {
    /** Atomically authenticate, join and re-open a fresh MLS group with its owner-bound
     * SQLCipher KeyPackage, first-observed pins and shared delivery cursor. */
    suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto): Boolean

    /** Only a previously bound group may use the matching session-bound server exit boundary.
     * Implementations that do not support preserving old history must fail closed. */
    suspend fun acceptRejoinEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto, exit: MlsGroupExitBoundaryDto): Boolean = false

    /** Return only re-opened, native-persisted Welcomes whose server ACK was not confirmed. */
    suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt>

    /** Only after an idempotent server ACK. Never grants a send permit. */
    suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt)
}
