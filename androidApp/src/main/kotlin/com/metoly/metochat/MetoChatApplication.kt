package com.metoly.metochat

import android.app.Application
import com.metoly.metochat.di.initKoin

class MetoChatApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // supabase-kt obtains the application context itself through androidx.startup.
        initKoin()
    }
}
