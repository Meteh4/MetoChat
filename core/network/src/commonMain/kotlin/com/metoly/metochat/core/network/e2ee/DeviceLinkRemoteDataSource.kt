@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.network.e2ee

import com.metoly.metochat.core.crypto.EncryptedMessage

/** Short-lived encrypted relay for one-time account-key linking between two signed-in installations. */
public interface DeviceLinkRemoteDataSource {

    /** Creates a three-minute request scoped to the current account and target public key. */
    public suspend fun createRequest(token: String, targetPublicKey: String): String

    /** Stores the source device's encrypted key bundle; the request is single-completion. */
    public suspend fun completeRequest(requestId: String, token: String, envelope: EncryptedMessage)

    /** Atomically consumes a ready envelope once, or returns `null` while still waiting. */
    public suspend fun consumeRequest(requestId: String, token: String): EncryptedMessage?
}
