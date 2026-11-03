@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.app.Application
import com.metoly.metochat.core.data.notification.AndroidFirebaseApp
import com.metoly.metochat.core.domain.notification.MlsReadCommitListener
import com.metoly.metochat.di.initKoin
import com.metoly.metochat.push.AndroidMlsReadCommitListener
import com.metoly.metochat.push.AppNotifications
import com.metoly.metochat.push.PushHousekeeping
import com.metoly.metochat.restorePersistedIncomingShares
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

class MetoChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // supabase-kt obtains the application context itself through androidx.startup;
        // native sign-in (Credential Manager) gets it from Koin.
        initKoin {
            androidContext(this@MetoChatApplication)
            // The eager conversation repository must see this before its read-replay loop starts.
            modules(module {
                single<MlsReadCommitListener> { AndroidMlsReadCommitListener(androidContext()) }
            })
        }
        restorePersistedIncomingShares()
        // Account and panel cleanup must run even if FCM starts the process without an activity.
        PushHousekeeping.start(this)
        // Before any other component of this process: a push starts a process that has no screen and
        // hands the message straight to the messaging service, and every Firebase component resolves
        // the default app on its own. Initializing it when the app first registers was too late there
        // (ADR 0013); without a complete configuration this only logs why push stays off.
        AndroidFirebaseApp.initialize(this)
        // Before the first push arrives; Android 8+ needs the channels to show anything.
        AppNotifications.createChannels(this)
    }
}
