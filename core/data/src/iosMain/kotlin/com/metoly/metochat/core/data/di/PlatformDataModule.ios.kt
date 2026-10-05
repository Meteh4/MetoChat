package com.metoly.metochat.core.data.di

import org.koin.core.module.Module
import org.koin.dsl.module

// The iOS NativeIdTokenSource wraps Swift code (AuthenticationServices + GoogleSignIn SDK) and is
// therefore bound by the `:shared` framework entry point (`initKoin(nativeSignIn:)`), not here.
internal actual val platformDataModule: Module = module { }
