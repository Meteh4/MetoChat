@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.message

import com.metoly.metochat.core.data.common.signedInUserId
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.message.TypingTimings
import com.metoly.metochat.core.domain.message.repository.TypingRepository
import com.metoly.metochat.core.model.auth.AuthState
import com.metoly.metochat.core.model.conversation.ConversationId
import com.metoly.metochat.core.model.user.UserId
import com.metoly.metochat.core.network.message.TypingRemoteDataSource
import com.metoly.metochat.core.network.message.dto.TypingEventDto
import kotlin.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@OptIn(ExperimentalCoroutinesApi::class)
internal class SupabaseTypingRepository(
    private val remote: TypingRemoteDataSource,
    private val sessionRepository: SessionRepository,
    private val expiry: Duration = TypingTimings.EXPIRY,
) : TypingRepository {

    override fun observeTypingUserIds(conversationId: ConversationId): Flow<Set<UserId>> =
        sessionRepository.signedInUserId().flatMapLatest { userId ->
            if (userId == null) flowOf(emptySet()) else typingUserIds(conversationId, userId)
        }

    override suspend fun setTyping(conversationId: ConversationId, isTyping: Boolean) {
        val userId = (sessionRepository.authState.value as? AuthState.SignedIn)?.user?.id ?: return
        remote.sendTypingEvent(conversationId.value, TypingEventDto(userId = userId, isTyping = isTyping))
    }

    /** Each typing participant has an expiry timer; a new signal restarts it, "stopped" or expiry ends it. */
    private fun typingUserIds(conversationId: ConversationId, myUserId: String): Flow<Set<UserId>> =
        channelFlow {
            val lock = Mutex()
            val timers = HashMap<String, Job>()

            suspend fun publish() {
                send(lock.withLock { timers.keys.mapTo(HashSet()) { UserId(it) } })
            }

            send(emptySet())
            remote.typingEvents(conversationId.value).collect { event ->
                val userId = event.userId
                if (userId == myUserId) return@collect
                lock.withLock {
                    timers.remove(userId)?.cancel()
                    if (event.isTyping) {
                        timers[userId] = launch {
                            delay(expiry)
                            val self = coroutineContext.job
                            val expired = lock.withLock {
                                // Only if no newer signal replaced this timer meanwhile.
                                (timers[userId] === self).also { isCurrent -> if (isCurrent) timers.remove(userId) }
                            }
                            if (expired) publish()
                        }
                    }
                }
                publish()
            }
        }.distinctUntilChanged()
}
