@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIScreen
import platform.UIKit.UIUserInterfaceStyle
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
        ) { _ ->
            applyIosUserInterfaceStyle(currentOverride)
        }
        onDispose {
            center.removeObserver(observer)
        }
    }
}

/**
 * Reads `UIScreen.mainScreen.traitCollection` directly so a temporary `UIWindow.overrideUserInterfaceStyle`
 * held during a circular reveal never masks the operating system's real light/dark appearance when
 * the user switches back to `System` or toggles Control Center.
 */
@Composable
public actual fun rememberDeviceSystemDarkTheme(): Boolean {
    val composeTraitDark = isSystemInDarkTheme()
    var screenDark by remember { mutableStateOf(readIosScreenDarkTheme()) }

    SideEffect {
        val latest = readIosScreenDarkTheme()
        if (screenDark != latest) {
            screenDark = latest
        }
    }

    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            name = UIApplicationDidBecomeActiveNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            screenDark = readIosScreenDarkTheme()
        }
        onDispose {
            center.removeObserver(observer)
        }
    }

    // Touch composeTraitDark so Control Center toggles in Split View / Slide Over recompose this site.
    return if (composeTraitDark) readIosScreenDarkTheme() else screenDark
}

@Composable
internal actual fun rememberIsReduceMotionEnabled(): Boolean {
    var reduceMotion by remember { mutableStateOf(UIAccessibilityIsReduceMotionEnabled()) }
    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            name = UIAccessibilityReduceMotionStatusDidChangeNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            reduceMotion = UIAccessibilityIsReduceMotionEnabled()
        }
        onDispose {
            center.removeObserver(observer)
        }
    }
    return reduceMotion
}

private const val MAX_APP_WINDOW_LEVEL = 10_000.0

internal fun findActiveIosWindows(): List<UIWindow> {
    val result = ArrayList<UIWindow>()
    UIApplication.sharedApplication.connectedScenes.forEach { scene ->
        val windowScene = scene as? UIWindowScene ?: return@forEach
        windowScene.windows.forEach { entry ->
            val window = entry as? UIWindow ?: return@forEach
            val isVisibleAppWindow = !window.hidden &&
                window.alpha > 0.0 &&
                window.windowLevel < MAX_APP_WINDOW_LEVEL &&
                window.subviews.isNotEmpty()
            if (isVisibleAppWindow) {
                result.add(window)
            }
        }
    }
    return result
}

private fun readIosScreenDarkTheme(): Boolean =
    UIScreen.mainScreen.traitCollection.userInterfaceStyle == UIUserInterfaceStyle.UIUserInterfaceStyleDark

private fun applyIosUserInterfaceStyle(darkThemeOverride: Boolean?) {
    val style = when (darkThemeOverride) {
        null -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        false -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
        true -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
    }
    UIApplication.sharedApplication.connectedScenes.forEach { scene ->
        val windowScene = scene as? UIWindowScene ?: return@forEach
        windowScene.windows.forEach { entry ->
            val window = entry as? UIWindow ?: return@forEach
            if (window.overrideUserInterfaceStyle != style) {
                window.overrideUserInterfaceStyle = style
            }
            val rootController = window.rootViewController
            if (rootController != null && rootController.overrideUserInterfaceStyle != style) {
                rootController.overrideUserInterfaceStyle = style
            }
        }
    }
}
