package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.model.message.Message
import com.metoly.metochat.core.model.message.MessageId
import kotlinx.serialization.Serializable

/**
 * Display order, newest first: by server time, then by id. Matches the database ordering
 * (`created_at desc, id desc`): canonical lower-case UUID strings sort like Postgres `uuid` values.
 */
internal val NewestFirst: Comparator<Message> =
    compareByDescending<Message> { it.sentAt }.thenByDescending { it.id.value }

/**
 * In-memory messages of one conversation.
 *
 * @property messages newest first, no duplicates.
 * @property hasOlder whether messages older than the last one exist on the server (meaningful
 * only while [isLoaded]).
 * @property isLoaded whether [messages] is known to be a gap-free run of the newest messages,
 * i.e. the newest page was fetched while the conversation is being watched. A cache nobody
 * watches is [detached]: it still holds the last known messages for an instant display, but may
 * miss messages until the next refresh.
 */
@Serializable
internal data class MessageCache(
    val messages: List<Message> = emptyList(),
    val hasOlder: Boolean = false,
    val isLoaded: Boolean = false,
) {

    /**
     * Applies a freshly fetched newest page (newest first, at most [pageSize] messages).
     *
     * - Cached messages newer than the page are kept: they were confirmed after the page was read
     *   (messages are never deleted).
     * - Cached older messages are kept only if the cache [isLoaded] and reaches into the page;
     *   otherwise the cache restarts from the page and older messages are loaded again on demand.
     */
    fun mergeNewest(page: List<Message>, pageSize: Int): MessageCache {
        val pageOldest = page.lastOrNull()
            ?: return MessageCache(messages = messages, hasOlder = false, isLoaded = true)
        val isComplete = page.size < pageSize
        val connects = isLoaded && messages.isNotEmpty() && NewestFirst.compare(messages.first(), pageOldest) <= 0
        val keepsOlder = !isComplete && connects

        val pageIds = page.mapTo(HashSet()) { it.id }
        val kept = messages.filter { cached ->
            cached.id !in pageIds && when {
                NewestFirst.compare(cached, pageOldest) < 0 -> true
                else -> keepsOlder
            }
        }
        return MessageCache(
            messages = (page + kept).sortedWith(NewestFirst),
            hasOlder = when {
                isComplete -> false
                keepsOlder -> hasOlder
                else -> true
            },
            isLoaded = true,
        )
    }

    /**
     * Appends a page fetched before [expectedOldest]. Ignored when the cache changed meanwhile
     * (e.g. a refresh restarted it), because the page might not connect any more.
     */
    fun appendOlder(expectedOldest: MessageId, page: List<Message>, pageSize: Int): MessageCache {
        if (messages.lastOrNull()?.id != expectedOldest) return this
        val known = messages.mapTo(HashSet()) { it.id }
        return copy(
            messages = messages + page.filter { it.id !in known }.sortedWith(NewestFirst),
            hasOlder = page.size >= pageSize,
        )
    }

    /** Adds a message this device just sent (no-op if already present). */
    fun insert(message: Message): MessageCache =
        if (messages.any { it.id == message.id }) this else copy(messages = (messages + message).sortedWith(NewestFirst))

    /**
     * Called when nobody watches the conversation any more: keeps only the newest [pageSize]
     * messages (bounded memory) and stops trusting the cache to be complete, because messages
     * that arrive meanwhile are not observed.
     */
    fun detached(pageSize: Int): MessageCache = MessageCache(
        messages = messages.take(pageSize),
        hasOlder = hasOlder || messages.size > pageSize,
        isLoaded = false,
    )
}
