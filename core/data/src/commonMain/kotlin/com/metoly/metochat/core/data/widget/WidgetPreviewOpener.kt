package com.metoly.metochat.core.data.widget

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.conversation.SealedPreviewOpener
import com.metoly.metochat.core.data.message.toDomain
import com.metoly.metochat.core.database.entity.MessageEntity
import com.metoly.metochat.core.domain.message.repository.MessageRepository
import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.model.conversation.ConversationPreview
import com.metoly.metochat.core.model.message.MessageContent
import com.metoly.metochat.core.model.message.MessageId

/** Only the app may open ciphertext; neither native widget reads the E2EE keys or Room. */
internal interface WidgetPreviewOpener {
    suspend fun conversation(preview: ConversationPreview): ConversationPreview
    suspend fun incoming(row: MessageEntity): MessageContent?

    /** Tests without E2EE never fabricate a successful opening. */
    companion object None : WidgetPreviewOpener {
        override suspend fun conversation(preview: ConversationPreview): ConversationPreview = preview
        override suspend fun incoming(row: MessageEntity): MessageContent? = null
    }
}

/** Reuses the chat list's trust checks and the timeline's authenticated decryption use case. */
internal class TrustedWidgetPreviewOpener(
    private val chats: SealedPreviewOpener,
    private val messages: MessageRepository,
    private val decrypt: DecryptMessageUseCase,
) : WidgetPreviewOpener {
    override suspend fun conversation(preview: ConversationPreview): ConversationPreview =
        suspendRunCatching { chats.open(preview) }.getOrNull() ?: preview

    override suspend fun incoming(row: MessageEntity): MessageContent? {
        if (!row.isEncrypted) return null
        return suspendRunCatching {
            // DecryptMessageUseCase fetches by id; reject a stale snapshot row if it now belongs
            // to another conversation, sender or client id. Check again after opening to prevent a
            // concurrent update from relabelling the plaintext under a different widget card.
            val id = MessageId(row.id)
            val expected = row.toDomain()
            if (expected.content !is MessageContent.Encrypted) return@suspendRunCatching null
            if (messages.storedMessage(id) != expected) return@suspendRunCatching null
            val opened = (decrypt(id) as? AppResult.Success)?.data
            if (messages.storedMessage(id) != expected) return@suspendRunCatching null
            opened?.takeUnless { it is MessageContent.Encrypted || it == MessageContent.Deleted }
        }.getOrNull()
    }
}
