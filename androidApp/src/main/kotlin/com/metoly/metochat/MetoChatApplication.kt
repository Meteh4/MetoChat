@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import android.app.Application
import com.metoly.metochat.core.data.notification.AndroidFirebaseApp
import com.metoly.metochat.di.initKoin
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.manualFileKitCoreInitialization
import com.metoly.metochat.restorePersistedIncomingShares
import com.metoly.metochat.push.AppNotifications
import com.russhwolf.settings.SettingsInitializer
import org.koin.android.ext.koin.androidContext

class MetoChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // AndroidX Startup initializes FileKit only in the default process. The debug process-death
        // probe has its own application process, so initialize it before Koin creates Room/DAOs.
        FileKit.manualFileKitCoreInitialization(this)
        // Supabase Auth uses a process-local no-arg Settings initializer for session storage.
        SettingsInitializer().create(this)
        // supabase-kt obtains the application context itself through androidx.startup;
        // native sign-in (Credential Manager) gets it from Koin.
        initKoin {
            androidContext(this@MetoChatApplication)
        }
        restorePersistedIncomingShares()
        // Before any other component of this process: a push starts a process that has no screen and
        // hands the message straight to the messaging service, and every Firebase component resolves
        // the default app on its own. Initializing it when the app first registers was too late there
        // (ADR 0013); without a complete configuration this only logs why push stays off.
        AndroidFirebaseApp.initialize(this)
        // Before the first push arrives; Android 8+ needs the channels to show anything.
        AppNotifications.createChannels(this)
    }
}
