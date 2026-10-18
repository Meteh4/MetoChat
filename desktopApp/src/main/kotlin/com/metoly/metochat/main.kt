@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.metoly.metochat.di.initKoin
import com.metoly.metochat.platform.initDesktopPlatform

fun main() {
    initDesktopPlatform()
    initKoin()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "MetoChat",
            state = rememberWindowState(size = DpSize(width = 480.dp, height = 860.dp)),
        ) {
            App()
        }
    }
}
