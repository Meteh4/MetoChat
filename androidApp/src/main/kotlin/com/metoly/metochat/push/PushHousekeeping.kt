@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.push

import android.content.Context
import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.auth.repository.SessionRepository
import com.metoly.metochat.core.domain.notification.repository.InAppNotificationCenter
import com.metoly.metochat.core.model.auth.AuthState
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform

/**
 * Keeps the notification panel in step with the running app (ADR 0023):
 *
 * - opening a chat drops its notification (the user is reading it);
 * - signing out or switching accounts drops every notification and cached picture;
 * - even a process started only by FCM rejects a surviving alert of another MLS owner.
 *
 * Started once per process after Koin starts in [com.metoly.metochat.MetoChatApplication].
 */
internal object PushHousekeeping {

    private val started = AtomicBoolean(false)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = context.applicationContext
        val koin = KoinPlatform.getKoin()
        val scope = koin.get<CoroutineScope>(named(APPLICATION_SCOPE))
        val notifications = ConversationNotifications(app)

        scope.launch {
            koin.get<InAppNotificationCenter>().activeConversation.filterNotNull().collectLatest { conversation ->
                withContext(Dispatchers.IO) { notifications.dismiss(conversation.value) }
            }
        }
        scope.launch {
            var lastOwner: String? = null
            koin.get<SessionRepository>().authState.collectLatest { state ->
                when (state) {
                    is AuthState.SignedIn -> {
                        val current = state.user.id
                        withContext(Dispatchers.IO) {
                            if (lastOwner != null && lastOwner != current ||
                                notifications.hasForeignMls(current)
                            ) notifications.cancelAll()
                        }
                        lastOwner = current
                    }
                    AuthState.SignedOut, is AuthState.PasswordRecovery -> {
                        withContext(Dispatchers.IO) { notifications.cancelAll() }
                        lastOwner = null
                    }
                    AuthState.Loading -> Unit // session restore is not permission to erase
                }
            }
        }
        scope.launch { withContext(Dispatchers.IO) { NotificationImages.prune(app) } }
    }
}
