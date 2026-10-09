package com.metoly.metochat.core.ui.permission

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import platform.Foundation.NSURL
import platform.Photos.PHPhotoLibrary
// presentLimitedLibraryPickerFromViewController is a PhotosUI category member of PHPhotoLibrary.
import platform.PhotosUI.*
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowScene
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@Composable
public actual fun rememberAppSettingsOpener(): (() -> Unit)? = remember {
    {
        NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let { url ->
            UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any>(), completionHandler = null)
        }
    }
}

@Composable
public actual fun rememberPhotoSelectionEditor(onFinished: () -> Unit): (() -> Unit)? {
    val currentOnFinished by rememberUpdatedState(onFinished)
    return remember {
        {
            val presenter = topViewController()
            if (presenter == null) {
                currentOnFinished()
            } else {
                PHPhotoLibrary.sharedPhotoLibrary().presentLimitedLibraryPickerFromViewController(presenter) { _ ->
                    // The callback arrives on an arbitrary queue.
                    dispatch_async(dispatch_get_main_queue()) { currentOnFinished() }
                }
            }
        }
    }
}

/** The view controller on top of the key window, which can present system UI. */
private fun topViewController(): UIViewController? {
    val window = UIApplication.sharedApplication.connectedScenes
        .mapNotNull { it as? UIWindowScene }
        .firstNotNullOfOrNull { scene -> scene.keyWindow }
    var controller = window?.rootViewController
    while (controller?.presentedViewController != null) controller = controller.presentedViewController
    return controller
}
