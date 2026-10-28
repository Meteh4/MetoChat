@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.repository

import com.metoly.metochat.core.crypto.EncryptedMessage

/** Relays a short-lived, owner-scoped device-link envelope without exposing its plaintext to Supabase. */
public interface DeviceLinkRepository {

    /** Creates a target-side request; [token] is a one-time secret and [targetPublicKey] is only public material. */
    public suspend fun createRequest(token: String, targetPublicKey: String): String

    /** Completes a request from an already-authenticated source device with an AEAD-sealed identity bundle. */
    public suspend fun completeRequest(requestId: String, token: String, envelope: EncryptedMessage)

    /** Atomically consumes the envelope once it arrives, or returns `null` while the source has not approved. */
    public suspend fun consumeRequest(requestId: String, token: String): EncryptedMessage?
}
