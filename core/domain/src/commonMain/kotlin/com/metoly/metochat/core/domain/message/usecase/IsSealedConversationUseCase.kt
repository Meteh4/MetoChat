@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.repository.MlsDeviceIdentity
import com.metoly.metochat.core.domain.message.repository.MlsDeviceSyncResult
import com.metoly.metochat.core.domain.message.repository.MlsEpochUpdateResult
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId

/**
 * Whether everything sent to a chat travels sealed: an E2EE direct chat (ADR 0048), or a group the
 * server has switched on (ADR 0057).
 *
 * The send path decides this for itself; the screens ask because a chat that seals its messages
 * must not hand anything to the server — the composer does not unfurl its links there and search
 * stays on this device. This policy is NOT proof of active encryption: a pending MLS-only chat or
 * an unavailable mode answer also returns true. The header uses [hasActiveGroupEncryption] for
 * a locally established legacy sealed group or a locally opened AND server-activated native MLS
 * cipher. Neither lock status independently verifies a person's identity or enables sending.
 * The server-side guard independently refuses plaintext writes.
 */
public class IsSealedConversationUseCase(private val repository: MessageRepository) {

    public suspend operator fun invoke(conversationId: ConversationId): Boolean =
        repository.requiresSealedSend(conversationId)

    /** A lock icon needs a locally opened, active cipher, not just a fail-closed send requirement. */
    public suspend fun hasActiveGroupEncryption(conversationId: ConversationId): Boolean =
        repository.hasActiveGroupEncryption(conversationId)

    /** True means MLS-only, false means the explicit legacy route, and null means unknown.
     * Legacy safety numbers belong to a different protocol and must never verify an MLS chat. */
    public suspend fun nativeMlsRoute(conversationId: ConversationId): Boolean? =
        repository.isNativeMlsConversation(conversationId)

    /** Only native locally signed MLS tree identities, never the server's own "verified" claim. */
    public suspend fun mlsDeviceIdentities(conversationId: ConversationId): List<MlsDeviceIdentity>? =
        repository.mlsDeviceIdentities(conversationId)

    public suspend fun compareMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String, code: String,
    ): Boolean = repository.compareMlsDeviceIdentity(conversationId, userId, deviceId, code)

    public suspend fun revokeMlsDeviceIdentity(
        conversationId: ConversationId, userId: UserId, deviceId: String,
    ): Boolean = repository.revokeMlsDeviceIdentity(conversationId, userId, deviceId)

    /** Does not perform an account membership change or grant a send permission. */
    public suspend fun syncMlsDevices(conversationId: ConversationId): MlsDeviceSyncResult =
        repository.syncMlsDevices(conversationId)

    /** Local-only hint: a durable owner-bound self-update awaits exact-Commit recovery. */
    public suspend fun hasPendingMlsEpoch(conversationId: ConversationId): Boolean =
        repository.hasPendingMlsEpoch(conversationId)

    /** Exact same-roster MLS self-update; retryOnly never stages a new Commit. */
    public suspend fun rotateMlsEpoch(
        conversationId: ConversationId, retryOnly: Boolean = false,
    ): MlsEpochUpdateResult = repository.rotateMlsEpoch(conversationId, retryOnly)
}
