@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.auth.AuthCallbackHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform

/**
 * Entry point for URLs opened by the OS (Android intents, iOS `onOpenURL`, a tapped notification).
 * It is safe to forward every incoming URL: a navigation deep link (a chat, the friend requests,
 * R-NAV-13) is turned into its synthetic back stack and the rest goes to the auth callback handler.
 */
fun handleDeepLink(url: String) {
    val koin = KoinPlatform.getKoinOrNull()
    if (koin == null) {
        Logger.withTag("DeepLinks").w { "Deep link received before Koin was started; ignoring." }
        return
    }
    if (koin.getOrNull<DeepLinkRoutes>()?.route(url) == true) {
        Logger.withTag("DeepLinks").d { "Navigation deep link received; waiting for the graph." }
        return
    }
    val scope = koin.get<CoroutineScope>(named(APPLICATION_SCOPE))
    val handler = koin.get<AuthCallbackHandler>()
    scope.launch { handler.handle(url) }
}
