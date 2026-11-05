@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.model.conversation.ConversationId

/**
 * Whether everything sent to a chat travels sealed: an E2EE direct chat (ADR 0048), or a group the
 * server has switched on (ADR 0057).
 *
 * The send path decides this for itself; the screens ask because a chat that seals its messages
 * must not hand anything to the server — the composer does not unfurl its links there, search runs
 * on this device, and the header may show the lock. A repository that cannot answer says "no",
 * and the server-side guard still refuses a plaintext row in an encrypted group, so a wrong answer
 * costs a refused action, never a silent downgrade.
 */
public class IsSealedConversationUseCase(private val repository: MessageRepository) {

    public suspend operator fun invoke(conversationId: ConversationId): Boolean =
        repository.requiresSealedSend(conversationId)
}
