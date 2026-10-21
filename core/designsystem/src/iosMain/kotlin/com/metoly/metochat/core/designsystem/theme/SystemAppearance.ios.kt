@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIUserInterfaceStyleDark
import platform.UIKit.UIUserInterfaceStyleLight
import platform.UIKit.UIUserInterfaceStyleUnspecified
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowDidBecomeVisibleNotification
import platform.UIKit.UIWindowScene

@Composable
internal actual fun SystemBarsEffect(darkTheme: Boolean): Unit = Unit

@Composable
public actual fun PlatformThemeOverrideEffect(darkThemeOverride: Boolean?) {
    val currentOverride by rememberUpdatedState(darkThemeOverride)

    SideEffect {
        applyIosUserInterfaceStyle(darkThemeOverride)
    }

    // Re-applies the active style whenever SwiftUI attaches its initial window after the first
    // composition or presents an auxiliary UIWindow later in the session.
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            name = UIWindowDidBecomeVisibleNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { notification ->
            val window = notification?.`object` as? UIWindow
            if (window != null) {
                window.applyStyle(currentOverride.toUiStyle())
            } else {
                applyIosUserInterfaceStyle(currentOverride)
            }
        }
        onDispose {
            center.removeObserver(observer)
        }
    }
}

private fun applyIosUserInterfaceStyle(darkThemeOverride: Boolean?) {
    val style = darkThemeOverride.toUiStyle()
    UIApplication.sharedApplication.connectedScenes.forEach { scene ->
        val windowScene = scene as? UIWindowScene ?: return@forEach
        windowScene.windows.forEach { entry ->
            val window = entry as? UIWindow ?: return@forEach
            window.applyStyle(style)
        }
    }
}

private fun UIWindow.applyStyle(style: UIUserInterfaceStyle) {
    overrideUserInterfaceStyle = style
    rootViewController?.overrideUserInterfaceStyle = style
}

private fun Boolean?.toUiStyle(): UIUserInterfaceStyle = when (this) {
    null -> UIUserInterfaceStyleUnspecified
    false -> UIUserInterfaceStyleLight
    true -> UIUserInterfaceStyleDark
}
