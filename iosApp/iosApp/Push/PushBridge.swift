import Foundation
import Shared
import UIKit
import UserNotifications

/// Swift implementation of the Kotlin `IosPushBridge` (see `:shared` iosMain): the notification
/// permission, the APNs device token and the notification delegate.
///
/// The instance is shared (`PushBridge.shared`) because two sides need the same state: Kotlin, which
/// registers the token with the server, and `PushAppDelegate`, which receives the APNs callbacks —
/// the UIApplication delegate is created by SwiftUI, so it cannot be the same object as the bridge.
///
/// The permission and the token are both asynchronous in iOS, so they are **cached** here and the
/// Kotlin side is told about every change through the listener:
/// - the permission is refreshed when the app comes forward and whenever the notification centre
///   asks this object anything (answering the system prompt or changing it in Settings both end up
///   as a refresh);
/// - the token is cached once APNs hands it over, and cleared when APNs reports a failure.
///
/// A push that arrives while the app is on screen is **not** shown by the system ([willPresent]
/// returns no presentation options): the running app announces the message with its own banner
/// (ADR 0013). A push the user taps opens the chat through the same deep link a link from outside
/// the app uses.
final class PushBridge: NSObject, IosPushBridge {

    /// One bridge for the whole process: see the class documentation.
    static let shared = PushBridge()

    private var permission: IosNotificationPermission = IosNotificationPermission.notDetermined
    private var deviceToken: String?
    private var listener: IosPushListener?
    private var isPermissionRefreshPending = false

    private override init() {
        super.init()
        // Set before the app finishes launching: a tap on a notification that started the app is
        // delivered to the delegate, and a late delegate would drop it.
        UNUserNotificationCenter.current().delegate = self
        // The user may have changed the permission in the Settings app while MetoChat was away.
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(appDidBecomeActive),
            name: UIApplication.didBecomeActiveNotification,
            object: nil
        )
        refreshPermission()
    }

    // MARK: - IosPushBridge

    func currentPermission() -> IosNotificationPermission {
        // Answer from the cache, but let the answer catch up: the caller is told through the listener.
        refreshPermission()
        return permission
    }

    func currentDeviceToken() -> String? {
        deviceToken
    }

    func registerForRemoteNotifications() {
        // Only the system can give a token; without a grant it answers with a failure, which clears it.
        DispatchQueue.main.async {
            UIApplication.shared.registerForRemoteNotifications()
        }
    }

    func setListener(listener: IosPushListener) {
        // Kotlin registers its listener right after Koin starts, on the main thread.
        assert(Thread.isMainThread, "IosPushBridge.listener must be set on the main thread")
        self.listener = listener
        listener.onPermissionChanged(permission: permission)
        listener.onDeviceTokenChanged(token: deviceToken)
    }

    // MARK: - APNs callbacks (called by PushAppDelegate)

    func didRegisterForRemoteNotifications(deviceToken data: Data) {
        let hex = data.map { String(format: "%02x", $0) }.joined()
        deviceToken = hex
        report { $0.onDeviceTokenChanged(token: hex) }
    }

    func didFailToRegisterForRemoteNotifications(error: Error) {
        // No token means no push: the server keeps nothing for this installation.
        deviceToken = nil
        report { $0.onDeviceTokenChanged(token: nil) }
        NSLog("APNs registration failed: \(error.localizedDescription)")
    }

    func didReceiveRemoteNotification(
        userInfo: [AnyHashable: Any],
        completionHandler: @escaping (UIBackgroundFetchResult) -> Void
    ) {
        // Only a silent push (content-available) reaches this path; the alert is shown by the system
        // or by the in-app banner, and the message itself arrives over the realtime channel. The one
        // silent push this version knows says the account read a chat on another device: its
        // delivered notifications go (ADR 0023). Answering is what matters: a silent push that is
        // not completed may cost the app its background budget.
        let handled = IosNotificationPanelKt.handleOrderedSilentPush(
            type: userInfo["type"] as? String,
            conversationId: userInfo["conversation_id"] as? String,
            messageProtocol: userInfo["protocol"] as? String,
            readDeliveryOrder: userInfo["read_delivery_order"] as? String,
            recipientId: userInfo["recipient_id"] as? String
        )
        NSLog(handled ? "Silent push handled" : "Silent push received")
        completionHandler(handled ? .newData : .noData)
    }

    // MARK: - Refresh

    @objc private func appDidBecomeActive() {
        refreshPermission()
    }

    /// Reads the permission from the system and reports a change; several calls at once cost one read.
    private func refreshPermission() {
        guard !isPermissionRefreshPending else { return }
        isPermissionRefreshPending = true
        UNUserNotificationCenter.current().getNotificationSettings { [weak self] settings in
            let mapped = PushBridge.map(settings.authorizationStatus)
            DispatchQueue.main.async {
                guard let self else { return }
                self.isPermissionRefreshPending = false
                guard mapped != self.permission else { return }
                self.permission = mapped
                self.listener?.onPermissionChanged(permission: mapped)
            }
        }
    }

    private static func map(_ status: UNAuthorizationStatus) -> IosNotificationPermission {
        switch status {
        case .notDetermined:
            return IosNotificationPermission.notDetermined
        case .denied:
            return IosNotificationPermission.denied
        default:
            // Authorized, provisional (delivered quietly to the Notification Center) and ephemeral
            // (App Clips) all mean the system accepts notifications from this app.
            return IosNotificationPermission.granted
        }
    }

    /// Reports on the main thread, which is where Kotlin expects platform callbacks.
    private func report(_ deliver: @escaping (IosPushListener) -> Void) {
        if Thread.isMainThread {
            listener.map(deliver)
        } else {
            DispatchQueue.main.async { [weak self] in self?.listener.map(deliver) }
        }
    }
}

// MARK: - UNUserNotificationCenterDelegate

extension PushBridge: UNUserNotificationCenterDelegate {

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        // The app is on screen: it announces the message itself, so the system shows nothing.
        refreshPermission()
        completionHandler([])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let userInfo = response.notification.request.content.userInfo
        // The same deep link the payload carries; the app decides what route it means.
        if let deepLink = userInfo["deep_link"] as? String {
            DeepLinksKt.handleDeepLink(url: deepLink)
        }
        refreshPermission()
        completionHandler()
    }
}
