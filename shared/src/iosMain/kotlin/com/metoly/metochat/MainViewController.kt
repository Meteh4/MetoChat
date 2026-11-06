@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.ui.window.ComposeUIViewController
import org.koin.mp.KoinPlatform
import platform.UIKit.UIViewController

@Suppress("FunctionName", "unused") // Called from Swift.
fun MainViewController(): UIViewController {
    // Koin must be started with the Swift native bridges before Compose creates the controller.
    check(KoinPlatform.getKoinOrNull() != null) {
        "Koin is not started. Call IosKoinInitializerKt.doInitKoin(...) in iOSApp.init first."
    }
    return ComposeUIViewController { App() }
}
