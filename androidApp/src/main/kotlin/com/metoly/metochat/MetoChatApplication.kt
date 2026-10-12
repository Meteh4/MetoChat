package com.metoly.metochat

import android.app.Application
import com.metoly.metochat.di.initKoin
import com.metoly.metochat.push.AppNotifications
import org.koin.android.ext.koin.androidContext

class MetoChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // supabase-kt obtains the application context itself through androidx.startup;
        // native sign-in (Credential Manager) gets it from Koin.
        initKoin {
            androidContext(this@MetoChatApplication)
        }
        // Before the first push arrives; Android 8+ needs the channel to show anything.
        AppNotifications.createChannel(this)
    }
}
