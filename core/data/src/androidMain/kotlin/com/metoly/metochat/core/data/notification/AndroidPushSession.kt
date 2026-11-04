@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.auth.AuthState
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.auth.user.UserSession
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.Koin
import org.koin.mp.KoinPlatform

/**
 * What the app shell's notification code needs to know about the running app before it acts on a
 * notification (ADR 0023): whether the signed-in account is ready, and which chat is on screen.
 *
 * A push starts a process without a screen, and in that process the session is still being
 * restored when the first notification arrives. Repositories refuse work (or drop it) until the
 * device database belongs to the signed-in user. A reply or a read receipt from the notification
 * panel therefore waits here first — briefly, with a timeout, because the notification panel is no
 * place to hang.
 *
 * A process that slept past its token's end (Android freezes cached apps) is a second kind of
 * "not ready": the session is there, but its access token is expired and being renewed. Both
 * waits cover it, so the first request after the wait carries a token the server accepts.
 */
public object AndroidPushSession {

    private val log = Logger.withTag("PushSession")

    /** A token this close to its end is not sent: the refresh that replaces it is due. */
    private val TOKEN_MARGIN = 10.seconds

    /**
     * Waits until the device database belongs to the signed-in user, i.e. repositories accept
     * writes. `false` when nobody is signed in, when Koin is not running, or when [timeout] passed.
     */
    public suspend fun awaitOwner(timeout: Duration): Boolean {
        val koin = KoinPlatform.getKoinOrNull() ?: return false.also { log.w { "Koin is not running" } }
        val owner = koin.get<LocalDataOwner>()
        val session = koin.get<SessionRepository>()
        val ready = withTimeoutOrNull(timeout) {
            val ownerReady = combine(owner.userId, session.authState) { userId, authState ->
                when {
                    userId != null && authState is AuthState.SignedIn &&
                        authState.user.id == userId -> true
                    authState is AuthState.SignedOut -> false
                    else -> null
                }
            }.filterNotNull().first()
            ownerReady && koin.get<Auth>().awaitUsableToken()
        } == true
        if (!ready) log.w { "The signed-in account was not ready within $timeout (${describe(koin)})" }
        return ready
    }

    /**
     * Waits until the session is restored, so requests carry the user's token; `true` when a user
     * is signed in. Enough for reading media; writes should wait for [awaitOwner].
     */
    public suspend fun awaitSession(timeout: Duration): Boolean {
        val koin = KoinPlatform.getKoinOrNull() ?: return false.also { log.w { "Koin is not running" } }
        val session = koin.get<SessionRepository>()
        val signedIn = withTimeoutOrNull(timeout) {
            session.authState.first { it !is AuthState.Loading } is AuthState.SignedIn &&
                koin.get<Auth>().awaitUsableToken()
        } == true
        if (!signedIn) log.w { "No signed-in session within $timeout (${describe(koin)})" }
        return signedIn
    }

    /** Only the published owner of this installation may accept account-scoped MLS push routing.
     * During sign-out, account switch and session restore the answer is null (not the last owner). */
    public fun currentOwnerIdOrNull(): String? = runCatching {
        val koin = KoinPlatform.getKoinOrNull() ?: return@runCatching null
        val ownerId = koin.get<LocalDataOwner>().userId.value ?: return@runCatching null
        val signedInId = (koin.get<SessionRepository>().authState.value as? AuthState.SignedIn)?.user?.id
        ownerId.takeIf { it == signedInId }
    }.getOrNull()

    /**
     * `true` while the chat [conversationId] is on screen: the user is reading it, so a notification
     * for it would only repeat what they see. `false` without a running Koin graph.
     */
    public fun isConversationOnScreen(conversationId: String): Boolean = runCatching {
        KoinPlatform.getKoin().get<InAppNotificationCenter>().activeConversation.value?.value == conversationId
    }.getOrDefault(false)

    /**
     * Returns once the access token is accepted by the server. Nothing to wait for without a
     * session; an expired token that supabase-kt is already renewing is waited for, one nobody
     * renews is refreshed here (which also restarts the automatic refresh). A failed or timed-out
     * refresh is NOT a ready session; callers keep a generic alert or retry after recovery.
     */
    private suspend fun Auth.awaitUsableToken(): Boolean {
        // A cold FCM/WorkManager process can publish an owner before Supabase restores its token.
        val current = sessionStatus.first { it is SessionStatus.Authenticated } as SessionStatus.Authenticated
        if (current.session.isUsable()) return true
        if (!isAutoRefreshRunning) {
            log.i { "The access token expired while nothing was renewing it; refreshing the session" }
            suspendRunCatching { refreshCurrentSession() }
                .onFailure { log.w { "Refreshing the expired session failed" } }
        } else {
            log.i { "The access token expired while the process slept; waiting for the refresh under way" }
            sessionStatus.first { it !is SessionStatus.Authenticated || it.session.isUsable() }
        }
        return (sessionStatus.value as? SessionStatus.Authenticated)?.session?.isUsable() == true
    }

    private fun UserSession.isUsable(): Boolean = expiresAt > Clock.System.now() + TOKEN_MARGIN

    /** What the waits looked at, for the log line that explains a timeout. */
    private fun describe(koin: Koin): String {
        val state = koin.get<SessionRepository>().authState.value
        val status = koin.get<Auth>().sessionStatus.value
        val session = (status as? SessionStatus.Authenticated)?.session
        val token = session?.let { if (it.isUsable()) "usable" else "expired" }
        val owner = if (koin.get<LocalDataOwner>().userId.value == null) "unknown" else "known"
        return "auth state ${state::class.simpleName}, session ${status::class.simpleName}, " +
            "token ${token ?: "none"}, database owner $owner"
    }
}
