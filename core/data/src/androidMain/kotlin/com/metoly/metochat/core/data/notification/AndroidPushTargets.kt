@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import android.content.Context
import co.touchlab.kermit.Logger
import com.metoly.metochat.core.domain.connectivity.repository.LiveUpdatesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.koin.mp.KoinPlatform

/**
 * The Firebase Installation ID (FID) of this installation, and what the app's Firebase service asks
 * before it shows a notification.
 *
 * In FID mode the FCM SDK hands the identifier to a `FirebaseMessagingService` callback, which may
 * arrive long after the app started (and in a process the push itself started), so the value is kept
 * here — in memory for the running app and on disk for the next start — and read by
 * [AndroidPushMessaging]. The app shell's service reports it through [onTargetRegistered].
 */
public object AndroidPushTargets {

    private const val PREFS_NAME: String = "metochat.push"
    private const val KEY_TARGET: String = "firebase_installation_id"

    private val target = MutableStateFlow<String?>(null)
    private var isLoaded: Boolean = false

    /** The target of this installation, `null` until FCM hands one over. */
    public fun observe(context: Context): StateFlow<String?> {
        loadStored(context)
        return target.asStateFlow()
    }

    /** Called by the app's `FirebaseMessagingService` when FCM registered this installation. */
    public fun onTargetRegistered(context: Context, installationId: String) {
        store(context, installationId)
    }

    /** Called by the app's `FirebaseMessagingService` when FCM no longer reaches this installation. */
    public fun onTargetUnregistered(context: Context) {
        store(context, null)
    }

    /**
     * `true` while the app is on screen. Notifications are then announced **inside** the app (the
     * banner), so the service shows no system notification; while the app is in the background — or
     * when a push started this process and no screen exists yet — it does. Without a running Koin
     * graph this reports `false` too: showing the notification is better than dropping the message.
     */
    public fun isAppInForeground(): Boolean = runCatching {
        KoinPlatform.getKoin().get<LiveUpdatesRepository>().isAppInForeground.value
    }.getOrDefault(false)

    private fun loadStored(context: Context) {
        if (isLoaded) return
        isLoaded = true
        val stored = runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_TARGET, null)
        }.getOrNull() ?: return
        target.value = stored
    }

    private fun store(context: Context, installationId: String?) {
        isLoaded = true
        target.value = installationId
        runCatching {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .apply { if (installationId == null) remove(KEY_TARGET) else putString(KEY_TARGET, installationId) }
                .apply()
        }.onFailure { error -> Logger.withTag("AndroidPush").w(error) { "Storing the push target failed" } }
    }
}
