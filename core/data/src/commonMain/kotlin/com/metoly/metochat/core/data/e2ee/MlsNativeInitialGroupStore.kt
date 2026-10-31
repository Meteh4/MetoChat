@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto

/**
 * Native protocol boundary, deliberately NOT implemented by Room or a test-only C ABI. The
 * eventual Android/iOS/Desktop implementation must use an owner-bound SQLCipher store and
 * OS-protected keys. A server directory response alone must NOT seed trusted signing-key pins;
 * first-use trust, identity changes, independent device authentication and rollback checks are
 * unsolved product requirements. Until implemented, no MLS coordinator has a native production
 * provider; the composer refuses to use MLS rather than downgrade to legacy messaging.
 */
internal interface MlsNativeInitialGroupStore {
    /** Reject a missing, changed or incomplete independently authenticated per-device pin set. */
    suspend fun verifyDirectory(
        ownerId: String,
        conversationId: String,
        senderDeviceId: String,
        roster: List<MlsWireRecipientDto>,
    ): Boolean

    /** Only the native store can generate the group ID, validate every package/ref/identity and
     * commit epoch 1, the group binding and immutable Welcome outbox atomically. */
    suspend fun prepareInitial(
        ownerId: String,
        conversationId: String,
        bootstrapId: String,
        senderDeviceId: String,
        membershipRevision: Int,
        roster: List<MlsWireRecipientDto>,
        claimed: List<MlsClaimedKeyPackageDto>,
    ): MlsProtectedWelcome

    /** An existing attempt must be re-opened and checked against its bound pins before retry. */
    suspend fun loadPrepared(ownerId: String, conversationId: String): MlsProtectedWelcome?

    /**
     * Return true ONLY after the target's own KeyPackage decrypts this Welcome, OpenMLS verifies
     * the pinned author and the entire exact member/ref set, and the group and receipt are
     * committed and successfully re-opened. An exact repeat may return true after rechecking the
     * stored wire. Never accept the server's acknowledged_at as evidence of a local join.
     */
    suspend fun acceptInitial(ownerId: String, recipientDeviceId: String, welcome: MlsReceivedWelcomeDto): Boolean
}
