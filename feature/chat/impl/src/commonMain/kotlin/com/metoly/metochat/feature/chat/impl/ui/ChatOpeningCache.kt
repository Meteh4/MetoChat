@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import com.metoly.metochat.core.domain.message.usecase.DecryptMessageUseCase
import com.metoly.metochat.core.domain.message.usecase.SealedTimelineOpener
import com.metoly.metochat.core.model.conversation.ConversationId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * The last renderable message state of a few recently opened chats, for this signed-in user only.
 *
 * A chat route gets a new ViewModel after it was popped. Without this session cache that ViewModel
 * starts with an empty loading state even though the repository already knows the timeline. The
 * cached state is shown immediately (stale-while-revalidate), then the ordinary live streams and
 * decryption replace it. It is only an opening snapshot, never a substitute for key-trust checks.
 *
 * All reads check the current user. Opening a chat after an account switch drops the previous
 * account's entries instead of exposing even one frame of its messages. Nothing is persisted.
 */
internal class ChatOpeningCache(
    private val currentUserId: () -> String?,
    private val maxEntries: Int = MAX_CACHED_CONVERSATIONS,
) {

    init {
        require(maxEntries > 0)
    }

    private val cache = MutableStateFlow<CacheState?>(null)

    // Bounded, account-scoped decryptors shared by chat and search. A warm search never
    // decrypts the same ciphertext again; the opener's mutex also deduplicates concurrent work.
    private val openers = MutableStateFlow<OpenerCacheState?>(null)

    fun timelineOpener(conversationId: ConversationId, decrypt: DecryptMessageUseCase): SealedTimelineOpener {
        val owner = ownerOrClear() ?: return SealedTimelineOpener(
            decryptMessage = { decrypt.openWithReply(it) },
            currentKeyState = { decrypt.openingKeyState(conversationId) },
        )
        var selected: SealedTimelineOpener? = null
        openers.update { current ->
            val entries = LinkedHashMap(current?.takeIf { it.viewerId == owner }?.entries.orEmpty())
            val opener = entries.remove(conversationId.value) ?: SealedTimelineOpener(
                decryptMessage = { decrypt.openWithReply(it) },
                currentKeyState = { decrypt.openingKeyState(conversationId) },
            )
            entries[conversationId.value] = opener
            while (entries.size > maxEntries) entries.remove(entries.keys.first())
            selected = opener
            OpenerCacheState(owner, entries)
        }
        return checkNotNull(selected)
    }

    /** What a new ViewModel can show before its first flow emission, or `null` for a cold chat. */
    fun initialMessages(conversationId: ConversationId): MessagesState? {
        val owner = ownerOrClear() ?: return null
        var messages: MessagesState? = null
        cache.update { current ->
            val valid = current.forOwner(owner)
            messages = valid.entries[conversationId.value]
            valid
        }
        return messages
    }

    /** Remembers the latest renderable state for a later opening of this chat. */
    fun put(conversationId: ConversationId, messages: MessagesState) {
        val owner = ownerOrClear() ?: return
        if (messages.viewerId != owner) return
        cache.update { current ->
            val valid = current.forOwner(owner)
            val entries = LinkedHashMap(valid.entries)
            entries.remove(conversationId.value)
            entries[conversationId.value] = messages
            while (entries.size > maxEntries) entries.remove(entries.keys.first())
            valid.copy(entries = entries)
        }
    }

    /** Drops a chat's snapshot when its content must be rebuilt from a changed trust state. */
    fun remove(conversationId: ConversationId) {
        val owner = ownerOrClear() ?: return
        cache.update { current ->
            val valid = current.forOwner(owner)
            valid.copy(
                entries = LinkedHashMap(valid.entries).apply { remove(conversationId.value) },
            )
        }
    }

    private fun ownerOrClear(): String? = currentUserId().also { userId ->
        openers.update { current -> current?.takeIf { userId != null && it.viewerId == userId } }
        if (userId == null) cache.value = null
    }

    private fun CacheState?.forOwner(owner: String): CacheState =
        this?.takeIf { it.viewerId == owner } ?: CacheState(viewerId = owner)

    private data class OpenerCacheState(
        val viewerId: String,
        val entries: LinkedHashMap<String, SealedTimelineOpener>,
    )

    private data class CacheState(
        val viewerId: String,
        val entries: LinkedHashMap<String, MessagesState> = LinkedHashMap(),
    )

    private companion object {
        /** A few recent chats, without retaining every timeline ever opened in the session. */
        const val MAX_CACHED_CONVERSATIONS = 4
    }
}
