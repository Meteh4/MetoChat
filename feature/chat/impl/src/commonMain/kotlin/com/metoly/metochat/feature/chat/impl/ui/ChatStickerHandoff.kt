@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import com.metoly.metochat.core.model.message.MessageDraft
import com.metoly.metochat.core.model.sticker.StickerRef
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter

/** One-shot commands from the sticker destination back to the chat entry that owns send/editor state. */
internal class ChatStickerHandoff {
    private val requests = MutableSharedFlow<Event>(extraBufferCapacity = 16)

    fun selectPack(conversationId: ConversationId, packId: String) =
        submit(Event.SelectPack(conversationId, packId))

    fun clearPack(conversationId: ConversationId, packId: String) =
        submit(Event.ClearPack(conversationId, packId))

    fun send(conversationId: ConversationId, draft: MessageDraft, ref: StickerRef) =
        submit(Event.Send(conversationId, draft, ref))

    fun createFromPhoto(conversationId: ConversationId, packId: String, file: LocalFile) =
        submit(Event.CreateFromPhoto(conversationId, packId, file))

    fun observe(conversationId: ConversationId): Flow<Event> = requests.filter { it.conversationId == conversationId }

    private fun submit(event: Event) {
        check(requests.tryEmit(event)) { "Sticker handoff queue is full" }
    }

    sealed interface Event {
        val conversationId: ConversationId
        class SelectPack(override val conversationId: ConversationId, val packId: String) : Event
        class ClearPack(override val conversationId: ConversationId, val packId: String) : Event
        class Send(override val conversationId: ConversationId, val draft: MessageDraft, val ref: StickerRef) : Event
        class CreateFromPhoto(
            override val conversationId: ConversationId,
            val packId: String,
            val file: LocalFile,
        ) : Event
    }
}
