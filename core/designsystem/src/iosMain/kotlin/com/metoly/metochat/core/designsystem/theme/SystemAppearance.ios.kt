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
import platform.QuartzCore.CALayer
import platform.QuartzCore.CAMetalLayer
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIAccessibilityReduceMotionStatusDidChangeNotification
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIScreen
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowDidBecomeVisibleNotification
import platform.UIKit.UIWindowScene

private const val MAX_APP_WINDOW_LEVEL = 10_000.0

/**
 * The dark / light requests of the surfaces on screen, innermost last: the same [WindowBarStack]
 * the Android chrome uses. An iOS app has one window per scene and no per-window bar styling, so
 * a single stack serves every window.
 */
private val chromeBars = WindowBarStack()

/** The topmost surface's resolved theme; `null` until a theme has composed. */
private var chromeBarsDark: Boolean? = null

/** The user's theme preference (`null`: follow the system), as the theme transition shows it. */
private var themePreference: Boolean? = null

/**
 * iOS draws the status bar glyphs, the home indicator and the keyboard itself, and takes their
 * colour from the window's interface style. A dark surface therefore has to say so here, or the
 * system draws **black glyphs on the black media viewer** (and a black home indicator), which is
 * what the viewer did while this effect was a no-op: Android had [SystemBarsEffect], iOS had
 * nothing.
 *
 * The topmost surface decides, so a dark viewer over a light chat lifts the chrome to light
 * glyphs and closing it puts them back (the same nesting [WindowBarStack] models for Android).
 */
@Composable
internal actual fun SystemBarsEffect(darkTheme: Boolean) {
    val token = remember { Any() }
    SideEffect {
        chromeBarsDark = chromeBars.set(token, darkTheme)
        applyIosChrome()
    }
    DisposableEffect(token) {
        onDispose {
            chromeBarsDark = chromeBars.remove(token)
            applyIosChrome()
        }
    }
}

/** Applies the interface style the surfaces ask for, the user's preference standing in for none. */
private fun applyIosChrome() {
    applyIosUserInterfaceStyle(chromeBarsDark ?: themePreference)
}

@Composable
public actual fun PlatformThemeOverrideEffect(darkThemeOverride: Boolean?) {
    val currentOverride by rememberUpdatedState(darkThemeOverride)

    SideEffect {
        themePreference = currentOverride
        applyIosChrome()
    }

    DisposableEffect(Unit) {
        val center = NSNotificationCenter.defaultCenter
        val observer = center.addObserverForName(
            name = UIWindowDidBecomeVisibleNotification,
            `object` = null,
            queue = NSOperationQueue.mainQueue,
        ) { _ ->
            applyIosChrome()
            // Skiko attaches `CAMetalLayer` during initial subview layout right after the window
            // becomes visible; re-apply on the next main-queue turn so sheet swapchains are
            // allocated with `framebufferOnly = false` from their very first drawable.
            NSOperationQueue.mainQueue.addOperationWithBlock {
                applyIosChrome()
            }
        }
        onDispose {
            center.removeObserver(observer)
        }
    }
}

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

    return if (composeTraitDark) readIosScreenDarkTheme() else screenDark
}

@Composable
internal actual fun rememberPlatformReduceMotion(): Boolean {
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

internal fun findActiveIosWindows(): List<UIWindow> {
    val result = ArrayList<UIWindow>()
    for (scene in UIApplication.sharedApplication.connectedScenes) {
        val windowScene = scene as? UIWindowScene ?: continue
        for (entry in windowScene.windows) {
            val window = entry as? UIWindow ?: continue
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

/**
 * Ensures every Skiko [CAMetalLayer] in [layer]'s subtree allocates readable swapchain textures
 * (`framebufferOnly = false`, i.e. `MTLTextureUsageShaderRead`) from startup so
 * `UIGraphicsImageRenderer` + `drawViewHierarchyInRect` copies full Retina Metal frames cleanly on
 * physical iPhones as well as Simulator.
 *
 * @return `true` if any [CAMetalLayer] transitioned from `true` to `false` during this walk.
 */
internal fun enableMetalLayerReadback(layer: CALayer): Boolean {
    var updated = false
    val metal = layer as? CAMetalLayer
    if (metal != null && metal.framebufferOnly) {
        metal.framebufferOnly = false
        updated = true
    }
    layer.sublayers?.forEach { child ->
        if (child is CALayer && enableMetalLayerReadback(child)) {
            updated = true
        }
    }
    return updated
}

private fun readIosScreenDarkTheme(): Boolean =
    UIScreen.mainScreen.traitCollection.userInterfaceStyle == UIUserInterfaceStyle.UIUserInterfaceStyleDark

private fun applyIosUserInterfaceStyle(darkThemeOverride: Boolean?) {
    val style = when (darkThemeOverride) {
        null -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
        false -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
        true -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
    }
    for (scene in UIApplication.sharedApplication.connectedScenes) {
        val windowScene = scene as? UIWindowScene ?: continue
        for (entry in windowScene.windows) {
            val window = entry as? UIWindow ?: continue
            enableMetalLayerReadback(window.layer)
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
