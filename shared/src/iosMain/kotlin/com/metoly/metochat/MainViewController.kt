@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.ui.window.ComposeUIViewController
import com.metoly.metochat.core.designsystem.decoration.MetoGlassDiagnostics
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import org.koin.mp.KoinPlatform
import platform.UIKit.UIViewController

@OptIn(ExperimentalNativeApi::class)
@Suppress("FunctionName", "unused") // Called from Swift.
fun MainViewController(): UIViewController {
    // Koin must be started with the Swift native bridges before Compose creates the controller.
    check(KoinPlatform.getKoinOrNull() != null) {
        "Koin is not started. Call IosKoinInitializerKt.doInitKoin(...) in iOSApp.init first."
    }
    // Haze's own logging, in debug builds only: it names the sources every glass surface sampled
    // and whether they had capture demand, which is the only way to tell "no backdrop in scope"
    // from "backdrop present but unsampled" on a device.
    if (Platform.isDebugBinary) MetoGlassDiagnostics(enabled = true)
    return ComposeUIViewController { App() }
}
