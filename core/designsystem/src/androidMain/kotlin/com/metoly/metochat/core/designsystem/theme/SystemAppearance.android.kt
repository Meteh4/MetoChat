@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.designsystem.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.provider.Settings
import android.view.View
import android.view.Window
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import java.util.WeakHashMap

private const val LIGHT_WINDOW_BACKGROUND = 0xFFFBF8FF.toInt()
private const val DARK_WINDOW_BACKGROUND = 0xFF131318.toInt()

private val windowStacks = WeakHashMap<Window, WindowBarStack>()

@Composable
internal actual fun SystemBarsEffect(darkTheme: Boolean) {
    if (LocalInspectionMode.current) return
    val view = LocalView.current
    val hostWindow = resolveHostWindow(view) ?: return
    val token = remember { Any() }

    SideEffect {
        val stack = windowStacks.getOrPut(hostWindow.window, ::WindowBarStack)
        val effectiveDark = stack.set(token, darkTheme)
        applyWindowAppearance(hostWindow, view, effectiveDark)
    }

    DisposableEffect(hostWindow.window, view, token) {
        onDispose {
            val stack = windowStacks[hostWindow.window] ?: return@onDispose
            val remainingDark = stack.remove(token)
            if (stack.isEmpty) {
                windowStacks.remove(hostWindow.window)
            }
            if (remainingDark != null) {
                applyWindowAppearance(hostWindow, view, remainingDark)
            }
        }
    }
}

@Composable
public actual fun PlatformThemeOverrideEffect(darkThemeOverride: Boolean?): Unit = Unit

@Composable
public actual fun rememberDeviceSystemDarkTheme(): Boolean = isSystemInDarkTheme()

@Composable
internal actual fun rememberIsReduceMotionEnabled(): Boolean {
    if (LocalInspectionMode.current) return false
    val context = LocalContext.current
    val scale = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)
    return scale == 0f
}

private class HostWindow(
    val window: Window,
    val isActivityWindow: Boolean,
)

private fun resolveHostWindow(view: View): HostWindow? {
    val dialogWindow = generateSequence(view.parent) { it.parent }
        .firstNotNullOfOrNull { parent -> (parent as? DialogWindowProvider)?.window }
    return if (dialogWindow != null) {
        HostWindow(window = dialogWindow, isActivityWindow = false)
    } else {
        view.context.findActivity()?.window?.let { activityWindow ->
            HostWindow(window = activityWindow, isActivityWindow = true)
        }
    }
}

private fun applyWindowAppearance(
    hostWindow: HostWindow,
    view: View,
    darkTheme: Boolean,
) {
    val controller = WindowCompat.getInsetsController(hostWindow.window, view)
    controller.isAppearanceLightStatusBars = !darkTheme
    controller.isAppearanceLightNavigationBars = !darkTheme
    // Only the root Activity window owns an opaque backing fill; dialog/sheet windows keep their
    // translucent scrim untouched.
    if (hostWindow.isActivityWindow) {
        hostWindow.window.decorView.setBackgroundColor(
            if (darkTheme) DARK_WINDOW_BACKGROUND else LIGHT_WINDOW_BACKGROUND,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
