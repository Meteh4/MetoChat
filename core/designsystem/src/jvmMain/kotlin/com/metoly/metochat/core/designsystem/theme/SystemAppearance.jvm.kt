@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import java.awt.Toolkit
import java.awt.Window
import javax.swing.RootPaneContainer

private const val MAC_WINDOW_APPEARANCE_KEY = "apple.awt.application.appearance"
private const val MAC_APPEARANCE_SYSTEM = "system"
private const val MAC_APPEARANCE_LIGHT = "NSAppearanceNameAqua"
private const val MAC_APPEARANCE_DARK = "NSAppearanceNameDarkAqua"
private const val WIN_DYNAMIC_WINDOW_PROPERTY = "win.dynamic.showwindow"

@Composable
internal actual fun SystemBarsEffect(darkTheme: Boolean): Unit = Unit

@Composable
@Suppress("unused")
public actual fun MetoSystemBarsOverride(darkTheme: Boolean): Unit = Unit

@Composable
public actual fun PlatformThemeOverrideEffect(darkThemeOverride: Boolean?) {
    SideEffect {
        val appearance = when (darkThemeOverride) {
            null -> MAC_APPEARANCE_SYSTEM
            false -> MAC_APPEARANCE_LIGHT
            true -> MAC_APPEARANCE_DARK
        }
        Window.getWindows().forEach { window ->
            val rootPane = (window as? RootPaneContainer)?.rootPane ?: return@forEach
            rootPane.putClientProperty(MAC_WINDOW_APPEARANCE_KEY, appearance)
        }
    }
}

@Composable
public actual fun rememberDeviceSystemDarkTheme(): Boolean = isSystemInDarkTheme()

@Composable
internal actual fun rememberPlatformReduceMotion(): Boolean =
    runCatching {
        Toolkit.getDefaultToolkit().getDesktopProperty(WIN_DYNAMIC_WINDOW_PROPERTY) == false
    }.getOrDefault(false)
