@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.metoly.metochat.di.initKoin
import com.metoly.metochat.platform.initDesktopPlatform
import java.io.File
import java.util.Locale

fun main() {
    initDesktopPlatform()
    initKoin()
    // Recover drops staged before an unexpected process exit.
    File(System.getProperty("java.io.tmpdir"), "metochat-incoming")
        .listFiles { file -> file.name.startsWith("pending-") && file.extension == "json" }
        ?.sortedBy { it.name }?.forEach { receipt -> runCatching { receiveIncomingShare(receipt.readText()) } }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "MetoChat",
            state = rememberWindowState(size = DpSize(width = 480.dp, height = 860.dp)),
        ) {
            val hovering = rememberShareDropTarget()
            Box(Modifier.fillMaxSize()) {
                App()
                if (hovering) {
                    val label = if (Locale.getDefault().language == "tr") "MetoChat’e paylaşmak için bırak" else "Drop to share with MetoChat"
                    Box(
                        Modifier.fillMaxSize().background(Color(0xCC131318)).semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) { Text(label, color = Color.White) }
                }
            }
        }
    }
}
