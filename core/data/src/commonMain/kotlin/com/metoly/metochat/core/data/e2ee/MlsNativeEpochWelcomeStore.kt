package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsEpochWelcomeDto

/** A successor Welcome is a NEW installation's own group origin, not evidence of prior access,
 * authorization to change an existing group's roster or independent identity verification. */
internal interface MlsNativeEpochWelcomeStore {
    /** Atomically authenticate, join and re-open the MLS group with its owner-bound SQLCipher
     * KeyPackage, first-observed pins and shared delivery cursor. Idempotent only for exact wire. */
    suspend fun acceptEpochWelcome(ownerId: String, recipientDeviceId: String,
        welcome: MlsEpochWelcomeDto): Boolean

    /** Return only re-opened, native-persisted Welcomes whose server ACK was not confirmed. */
    suspend fun unacknowledgedEpochWelcomes(ownerId: String): List<MlsRotationReceipt>

    /** Only after an idempotent server ACK. Never grants a send permit. */
    suspend fun markEpochWelcomeAcknowledged(ownerId: String, receipt: MlsRotationReceipt)
}
