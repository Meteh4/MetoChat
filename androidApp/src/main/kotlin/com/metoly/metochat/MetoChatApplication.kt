package com.metoly.metochat

import android.app.Application
import com.metoly.metochat.di.initKoin
import org.koin.android.ext.koin.androidContext

class MetoChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // supabase-kt obtains the application context itself through androidx.startup;
        // native sign-in (Credential Manager) gets it from Koin.
        initKoin {
            androidContext(this@MetoChatApplication)
        }
    }
}
