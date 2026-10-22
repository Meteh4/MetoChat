package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.media.LocalFile
import kotlinx.coroutines.flow.StateFlow

/** The root shell owns OS handoff; the chat owns staging and validation. */
public class ExternalChatShare internal constructor(private val intents: ChatOpenIntents) {
    public val delivered: StateFlow<String?> get() = intents.delivered
    public val completed: StateFlow<Set<String>> get() = intents.completed

    public fun acknowledgeCompletion(id: String) { intents.acknowledgeCompletion(id) }

    public fun cancel(id: String) { intents.cancelShare(id) }

    public fun prepare(id: String, conversationId: String, text: String, media: List<LocalFile>, audio: List<LocalFile>, documents: List<LocalFile>) {
        intents.requestShare(id, ConversationId(conversationId), text, media, audio, documents)
    }
}
