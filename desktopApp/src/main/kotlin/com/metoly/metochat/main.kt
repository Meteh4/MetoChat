@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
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
        // The tray's Quit entry ends the process, and this scope is the only thing that can (ADR 0042).
        LaunchedEffect(Unit) { configureDesktopTray(onQuit = { exitApplication() }) }
        Window(
            onCloseRequest = ::exitApplication,
            title = "MetoChat",
            icon = painterResource("icons/metochat.png"),
            state = rememberWindowState(size = DpSize(width = 480.dp, height = 860.dp)),
        ) {
            val hovering = rememberShareDropTarget()
            Box(Modifier.fillMaxSize()) {
                App()
                if (hovering) {
                    val label = if (Locale.getDefault().language == "tr") "MetoChat’e paylaşmak için bırak" else "Drop to share with MetoChat"
                    Box(
                        modifier = Modifier.fillMaxSize().background(Color(0xAA131318)).semantics { contentDescription = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        val shape = RoundedCornerShape(28.dp)
                        Column(
                            modifier = Modifier.padding(32.dp).border(1.dp, Color(0x804C56AF), shape)
                                .background(Color(0xFFF5F2FA), shape).padding(horizontal = 32.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("✦", color = Color(0xFF4C56AF), fontWeight = FontWeight.Bold)
                            Text(label, color = Color(0xFF343D96), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
