@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.EncryptedMessage
import com.metoly.metochat.core.domain.message.repository.DeviceLinkRepository
import com.metoly.metochat.core.network.e2ee.DeviceLinkRemoteDataSource

/** Transports only the AEAD-sealed identity bundle; Supabase never receives its plaintext. */
internal class SupabaseDeviceLinkRepository(
    private val remote: DeviceLinkRemoteDataSource,
) : DeviceLinkRepository {

    override suspend fun createRequest(token: String, targetPublicKey: String): String =
        remote.createRequest(token, targetPublicKey)

    override suspend fun completeRequest(requestId: String, token: String, envelope: EncryptedMessage) {
        remote.completeRequest(requestId, token, envelope)
    }

    override suspend fun consumeRequest(requestId: String, token: String): EncryptedMessage? =
        remote.consumeRequest(requestId, token)
}
