package com.metoly.metochat

import co.touchlab.kermit.Logger
import com.metoly.metochat.core.common.di.APPLICATION_SCOPE
import com.metoly.metochat.core.domain.auth.AuthCallbackHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.core.qualifier.named
import org.koin.mp.KoinPlatform

/**
 * Entry point for URLs opened by the OS (Android intents, iOS `onOpenURL`).
 * Non-auth URLs are ignored, so it is safe to forward every incoming URL.
 */
public fun handleDeepLink(url: String) {
    val koin = KoinPlatform.getKoinOrNull()
    if (koin == null) {
        Logger.withTag("DeepLinks").w { "Deep link received before Koin was started; ignoring." }
        return
    }
    val scope = koin.get<CoroutineScope>(named(APPLICATION_SCOPE))
    val handler = koin.get<AuthCallbackHandler>()
    scope.launch { handler.handle(url) }
}
