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
 * - signing out drops every notification and conversation shortcut, and the cached pictures —
 *   nothing of an account may stay behind in the panel.
 *
 * Started once per process from [com.metoly.metochat.MainActivity]; a process without a screen
 * (started by a push) has nothing to keep in step.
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
        // P01-031: the panel is cleared when the account **changes**, not only when somebody signs out. An account switch can go from one signed-in session
        // straight to another without passing through SignedOut, and the previous person's notifications would otherwise stay on the lock screen.
        scope.launch {
            var previousOwner: String? = null
            koin.get<SessionRepository>().authState.collectLatest { state ->
                val owner = when (state) {
                    is AuthState.SignedIn -> state.user.id
                    is AuthState.PasswordRecovery -> state.user.id
                    else -> null
                }
                val departing = previousOwner != null && owner != previousOwner
                previousOwner = owner
                if (departing) withContext(Dispatchers.IO) { notifications.cancelAll() }
            }
        }
        scope.launch { withContext(Dispatchers.IO) { NotificationImages.prune(app) } }
    }
}
