@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.network.e2ee.MlsClaimedKeyPackageDto
import com.metoly.metochat.core.network.e2ee.MlsReceivedWelcomeDto
import com.metoly.metochat.core.network.e2ee.MlsWireRecipientDto

/**
 * Native protocol boundary, deliberately NOT implemented by Room or the disposable probe.
 * Android/iOS/Desktop hosts bind an owner-bound SQLCipher store and OS-protected keys; their
 * current product/device behavior still needs validation. A server directory seeds only a
 * first-observed signing-key pin, never independently authenticated identity. Pending device
 * changes and rollback protection remain review/implementation gates. Missing provider or
 * unreadable vault stops MLS instead of downgrading to plaintext.
 */
internal interface MlsNativeInitialGroupStore {
    /** Reject missing, changed or incomplete *first-observed* per-device pins. This only checks
     * consistency with the local observation; it NEVER authenticates a person or authorizes send.
     * Each send separately requires the signed native tree, active relay roster/epoch and outbox. */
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
