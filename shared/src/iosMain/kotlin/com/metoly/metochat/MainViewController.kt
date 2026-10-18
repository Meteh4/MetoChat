@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.ui.window.ComposeUIViewController
import org.koin.mp.KoinPlatform
import platform.UIKit.UIViewController

@Suppress("FunctionName", "unused") // Called from Swift.
fun MainViewController(): UIViewController {
    // Koin must be started with the Swift native sign-in bridge (see `initKoin(nativeSignIn:)`).
    check(KoinPlatform.getKoinOrNull() != null) {
        "Koin is not started. Call IosKoinInitializerKt.doInitKoin(nativeSignIn:) in iOSApp.init first."
    }
    return ComposeUIViewController { App() }
}
