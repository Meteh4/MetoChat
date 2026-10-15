package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.auth.AuthState
import kotlin.time.Duration
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform

/**
 * What the app shell's notification code needs to know about the running app before it acts on a
 * notification (ADR 0023): whether the signed-in account is ready, and which chat is on screen.
 *
 * A push starts a process without a screen, and in that process the session is still being
 * restored when the first notification arrives. Repositories refuse work (or drop it) until the
 * device database belongs to the signed-in user, so a reply or a read receipt from the notification
 * panel waits here first — briefly, with a timeout, because the notification panel is no place to
 * hang.
 */
public object AndroidPushSession {

    /**
     * Waits until the device database belongs to the signed-in user, i.e. repositories accept
     * writes. `false` when nobody is signed in, when Koin is not running, or when [timeout] passed.
     */
    public suspend fun awaitOwner(timeout: Duration): Boolean {
        val koin = KoinPlatform.getKoinOrNull() ?: return false
        val owner = koin.get<LocalDataOwner>()
        val session = koin.get<SessionRepository>()
        return withTimeoutOrNull(timeout) {
            combine(owner.userId, session.authState) { userId, authState ->
                when {
                    userId != null -> true
                    authState is AuthState.SignedOut -> false
                    else -> null
                }
            }.filterNotNull().first()
        } ?: false
    }

    /**
     * Waits until the session is restored, so requests carry the user's token; `true` when a user
     * is signed in. Enough for reading media; writes should wait for [awaitOwner].
     */
    public suspend fun awaitSession(timeout: Duration): Boolean {
        val koin = KoinPlatform.getKoinOrNull() ?: return false
        val session = koin.get<SessionRepository>()
        val state = withTimeoutOrNull(timeout) { session.authState.first { it !is AuthState.Loading } }
        return state is AuthState.SignedIn
    }

    /**
     * `true` while the chat [conversationId] is on screen: the user is reading it, so a notification
     * for it would only repeat what they see. `false` without a running Koin graph.
     */
    public fun isConversationOnScreen(conversationId: String): Boolean = runCatching {
        KoinPlatform.getKoin().get<InAppNotificationCenter>().activeConversation.value?.value == conversationId
    }.getOrDefault(false)
}
