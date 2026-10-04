package com.metoly.metochat

import androidx.compose.ui.window.ComposeUIViewController
import com.metoly.metochat.di.initKoin
import platform.UIKit.UIViewController

@Suppress("FunctionName", "unused") // Called from Swift.
public fun MainViewController(): UIViewController {
    initKoin()
    return ComposeUIViewController { App() }
}
