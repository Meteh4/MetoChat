import Foundation
import Shared
import WidgetKit

/// Swift implementation of the Kotlin `IosWidgetBridge` (ADR 0049 §2).
///
/// WidgetKit is not visible to Kotlin/Native, so the app injects this bridge into Koin at launch.
/// The Kotlin publisher calls `reloadTimelines()` right after it writes the snapshot into the App
/// Group container — including the explicit signed-out snapshot — instead of waiting for the
/// 15-minute WidgetKit schedule or for the app to change scene phase. WidgetCenter must be touched
/// on the main thread, so the call is hopped there regardless of which coroutine published.
final class WidgetBridge: NSObject, IosWidgetBridge {

    func protectSnapshot(json: String) -> String? {
        WidgetSnapshotProtection.protect(json: json)
    }

    func forgetSnapshotKey() -> Bool {
        WidgetSnapshotProtection.forget()
    }

    func reloadTimelines() {
        if Thread.isMainThread {
            WidgetCenter.shared.reloadAllTimelines()
        } else {
            DispatchQueue.main.async {
                WidgetCenter.shared.reloadAllTimelines()
            }
        }
    }
}
