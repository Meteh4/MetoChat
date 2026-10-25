@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController

@OptIn(ExperimentalForeignApi::class)
@Composable
public actual fun rememberShareText(): ((String) -> Unit)? = remember {
    { text ->
        val activity = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
        val presenter = activeViewController()
        if (presenter != null) {
            // UIActivityViewController needs a popover anchor on iPad or it traps at presentation.
            activity.popoverPresentationController?.sourceView = presenter.view
            activity.popoverPresentationController?.sourceRect = presenter.view.bounds
            presenter.presentViewController(activity, animated = true, completion = null)
        }
    }
}

private fun activeViewController(): UIViewController? {
    var root: UIViewController? = null
    for (scene in UIApplication.sharedApplication.connectedScenes) {
        val windowScene = scene as? UIWindowScene ?: continue
        for (entry in windowScene.windows) {
            val window = entry as? UIWindow ?: continue
            if (!window.hidden && window.rootViewController != null) {
                root = window.rootViewController
                break
            }
        }
        if (root != null) break
    }
    var current = root
    while (true) {
        val presented = current?.presentedViewController ?: break
        current = presented
    }
    return current
}
