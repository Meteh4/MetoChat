import Shared
import UIKit

/// The UIApplication delegate, needed because APNs reports the device token to it — Kotlin cannot
/// subclass it (see `PushBridge`).
///
/// It only hands the callbacks over; the state lives in `PushBridge.shared`, which is also the
/// notification-centre delegate and the object Kotlin holds.
final class PushAppDelegate: NSObject, UIApplicationDelegate {

    func application(
        _ application: UIApplication,
        didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
        PushBridge.shared.didRegisterForRemoteNotifications(deviceToken: deviceToken)
    }

    func application(
        _ application: UIApplication,
        didFailToRegisterForRemoteNotificationsWithError error: Error
    ) {
        PushBridge.shared.didFailToRegisterForRemoteNotifications(error: error)
    }

    func application(
        _ application: UIApplication,
        didReceiveRemoteNotification userInfo: [AnyHashable: Any],
        fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void
    ) {
        PushBridge.shared.didReceiveRemoteNotification(userInfo: userInfo, completionHandler: completionHandler)
    }
}
