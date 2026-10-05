package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.data.auth.nativesignin.AndroidNativeIdTokenSource
import com.metoly.metochat.core.data.auth.nativesignin.ForegroundActivityTracker
import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.network.OAuthClientIds
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.dsl.module

internal actual val platformDataModule: Module = module {
    // Eager: it must observe activities from the very first one to know the current UI host.
    single(createdAtStart = true) { ForegroundActivityTracker(androidApplication()) }

    single<NativeIdTokenSource> {
        AndroidNativeIdTokenSource(
            appContext = androidContext(),
            activityTracker = get(),
            googleWebClientId = get<OAuthClientIds>().googleWebClientId,
        )
    }
}
