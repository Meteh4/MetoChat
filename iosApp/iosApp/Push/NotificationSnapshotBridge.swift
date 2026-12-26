import Foundation
import Shared

/// Kotlin publishes only an account-bound, server-preference-confirmed session snapshot. Swift stores
/// it in the notification extension's Keychain group, never the widget's group or an App Group file.
final class NotificationSnapshotBridge: NSObject, IosNotificationSnapshotBridge {
    func publishSnapshot(json: String) -> Bool {
        NotificationSnapshotStore.replace(json)
    }

    func forgetSnapshot() -> Bool {
        NotificationSnapshotStore.forget()
    }
}
