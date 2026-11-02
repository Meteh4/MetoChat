@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * One owner-bound native database and key lifecycle for *both* initial Welcome and application
 * ratchets. Two independent providers would let the app activate a group it cannot send from,
 * or accept a Welcome without the same trusted device pins. Platform providers are registered
 * for Android/iOS/Desktop; missing binaries or OS credentials still fail closed. Never substitute
 * the unencrypted experimental SQLite store or a fake.
 */
internal interface MlsNativeSessionStore : MlsNativeInitialGroupStore, MlsNativeApplicationStore,
    MlsNativeDraftStore, MlsNativeEnrollmentStore, MlsNativeIdentityStore {
    /** Only true if this installation's OS-protected database key, local MLS signing identity
     * and owner/device enrollment record are usable. A missing key, changed account or wrong
     * device MUST return false; the remote RPCs separately check live server revocation. */
    suspend fun isEnrolled(ownerId: String, deviceId: String): Boolean

    /** Until the protocol/device-change tests and policy review are complete, preserve the
     * verify-before-send requirement for EVERY device in this native group. Only an independent,
     * locally confirmed identity check may return true. A server directory reply or a Welcome
     * receipt cannot silently mark a recipient verified. Revocation/roster changes return false. */
    suspend fun isVerifiedForSend(ownerId: String, conversationId: String): Boolean
}
