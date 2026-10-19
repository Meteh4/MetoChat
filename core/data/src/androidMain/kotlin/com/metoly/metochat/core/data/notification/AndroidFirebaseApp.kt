@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import android.content.Context
import co.touchlab.kermit.Logger
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.metoly.metochat.core.network.FirebaseAndroidConfig
import org.koin.mp.KoinPlatform

/**
 * The default Firebase app of the running process, built from the Firebase values of this build.
 *
 * This build carries no `google-services.json` and applies no Google Services plugin (ADR 0013), so
 * nothing fills in the `google_app_id` resource that the SDK's own startup provider reads: until
 * something initializes the app, the process has none, and every Firebase component that resolves the
 * default one on its own fails with *"Default FirebaseApp is not initialized in this process"*.
 *
 * That is not a theoretical case: a push starts a process with no screen and hands the message
 * straight to the messaging service, which is exactly such a component. Waiting for the first
 * registration sync is therefore too late, which is why `MetoChatApplication` calls this before any
 * other component of the process can run (`androidApp`, the only Android entry point).
 */
public object AndroidFirebaseApp {

    private val log = Logger.withTag("AndroidFirebase")

    /**
     * Initializes the default app from the configuration of the dependency graph. Koin has to be up
     * already; the shell starts it first.
     *
     * @return `true` when a default app exists afterward; `false` when this build has no complete
     *   Firebase configuration, so Android push is unavailable and the settings screen says so.
     */
    public fun initialize(context: Context): Boolean {
        val config = runCatching { KoinPlatform.getKoin().get<FirebaseAndroidConfig>() }.getOrNull()
        if (config == null) {
            log.w { "Firebase stays uninitialized: the dependency graph is not up yet." }
            return false
        }
        return initialize(context, config)
    }

    /** The work itself, for the callers that already hold the configuration. */
    internal fun initialize(context: Context, config: FirebaseAndroidConfig): Boolean {
        // Idempotent: the second call finds the app of the first one.
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        if (!config.isConfigured) {
            log.w { "Android push is unavailable: this build carries no FIREBASE_* values (supabase/README.md §5.1)." }
            return false
        }
        return runCatching {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId(config.appId)
                    .setProjectId(config.projectId)
                    .setApiKey(config.apiKey)
                    .setGcmSenderId(config.senderId)
                    .build(),
            )
        }.fold(
            onSuccess = {
                log.i { "Firebase is ready in this process." }
                true
            },
            onFailure = { error ->
                log.e(error) { "Initializing Firebase failed; Android push is unavailable in this process." }
                false
            },
        )
    }
}
