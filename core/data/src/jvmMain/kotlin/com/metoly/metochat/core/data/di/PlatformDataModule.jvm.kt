package com.metoly.metochat.core.data.di

import com.metoly.metochat.core.data.auth.nativesignin.NativeIdTokenSource
import com.metoly.metochat.core.data.auth.nativesignin.UnsupportedNativeIdTokenSource
import org.koin.core.module.Module
import org.koin.dsl.module

// Desktop has no native Google/Apple SDK: OAuth runs in the system browser with a loopback
// redirect + PKCE (RFC 8252). Embedded web views are deliberately not used (Google blocks them).
internal actual val platformDataModule: Module = module {
    single<NativeIdTokenSource> { UnsupportedNativeIdTokenSource }
}
