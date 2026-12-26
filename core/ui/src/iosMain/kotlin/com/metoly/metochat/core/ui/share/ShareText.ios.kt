@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.ui.share

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UINavigationController
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UISplitViewController
import platform.UIKit.UITabBarController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

/** UIKit share sheets are modal; this main-thread-confined reference prevents rapid duplicate sheets. */
private var activeShareController: UIActivityViewController? = null

@OptIn(ExperimentalForeignApi::class)
@Composable
public actual fun rememberShareText(): ((String) -> Unit)? = remember {
    { text ->
        dispatch_async(dispatch_get_main_queue()) {
            if (activeShareController != null) return@dispatch_async
            val presenter = activeViewController() ?: return@dispatch_async
            if (presenter is UIActivityViewController) return@dispatch_async
            val activity = UIActivityViewController(activityItems = listOf(text), applicationActivities = null)
            activeShareController = activity
            activity.completionWithItemsHandler = { _, _, _, _ ->
                // UIKit documents this completion for both a completed action and cancellation.
                // Do not capture activity here: it owns this block and that would form a cycle.
                activeShareController = null
            }

            // UIActivityViewController traps on iPad without a source view and source rect. Anchor
            // at the presenter's centre without an arrow; recalculated bounds support split view.
            activity.popoverPresentationController?.let { popover ->
                val view = presenter.view
                popover.sourceView = view
                popover.sourceRect = view.bounds.useContents {
                    CGRectMake(
                        x = origin.x + size.width / 2.0,
                        y = origin.y + size.height / 2.0,
                        width = 0.0,
                        height = 0.0,
                    )
                }
                popover.permittedArrowDirections = 0uL
            }
            presenter.presentViewController(activity, animated = true, completion = null)
        }
    }
}

private fun activeViewController(): UIViewController? {
    var root: UIViewController? = null
    for (scene in UIApplication.sharedApplication.connectedScenes) {
        val windowScene = scene as? UIWindowScene ?: continue
        if (windowScene.activationState != UISceneActivationStateForegroundActive) continue
        val windows = windowScene.windows.filterIsInstance<UIWindow>()
        val window = windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull { !it.hidden }
        if (window?.rootViewController != null) {
            root = window.rootViewController
            break
        }
    }
    return root?.let(::visibleViewController)
}

/** Walks both modal and container-controller hierarchies to find an attached UIKit presenter. */
private fun visibleViewController(controller: UIViewController): UIViewController {
    controller.presentedViewController?.let { presented ->
        return visibleViewController(presented)
    }
    when (controller) {
        is UINavigationController -> controller.visibleViewController?.let { return visibleViewController(it) }
        is UITabBarController -> controller.selectedViewController?.let { return visibleViewController(it) }
        is UISplitViewController -> {
            val visible = controller.viewControllers.lastOrNull() as? UIViewController
            visible?.let { return visibleViewController(it) }
        }
    }
    return controller
}
