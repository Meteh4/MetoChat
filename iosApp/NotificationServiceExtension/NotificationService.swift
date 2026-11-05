import Foundation
import UserNotifications

/// APNs alert mutator. The original generic alert is kept until authentication AND (for photos)
/// the small attachment succeed. iOS timeouts, missing keys, disabled previews and all failures
/// deliver that original alert exactly once; no plaintext is written into push data or logs.
final class NotificationService: UNNotificationServiceExtension {
    private let gate = NSLock()
    private var handler: ((UNNotificationContent) -> Void)?
    private var original: UNNotificationContent?
    private var work: Task<Void, Never>?

    override func didReceive(_ request: UNNotificationRequest,
                             withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        gate.lock()
        original = request.content
        handler = contentHandler
        gate.unlock()
        guard let envelope = request.content.userInfo["sealed_message"] as? [String: Any] else {
            finish()
            return
        }
        work = Task { [weak self] in
            guard let self else { return }
            guard let snapshot = NotificationSnapshotStore.read(),
                  await NotificationPreviewPermission.confirmed(snapshot),
                  !Task.isCancelled,
                  let preview = NotificationPreviewCrypto.decode(envelope,
                                                                 routing: request.content.userInfo,
                                                                 snapshot: snapshot) else {
                self.finish()
                return
            }
            var attachment: UNNotificationAttachment?
            if let photo = preview.photo {
                // Do not reveal a caption as a partial preview of a failed or untrusted photo.
                attachment = await NotificationPhoto.attachment(photo, snapshot: snapshot)
                guard attachment != nil else { self.finish(); return }
            }
            guard !Task.isCancelled,
                  let changed = request.content.mutableCopy() as? UNMutableNotificationContent else {
                self.finish()
                return
            }
            let sender = (request.content.userInfo["sender_name"] as? String)
                .flatMap { $0.isEmpty ? nil : $0 } ?? "Someone"
            changed.body = request.content.userInfo["conversation_kind"] as? String == "group"
                ? "\(sender): \(preview.text)" : preview.text
            if let attachment { changed.attachments = [attachment] }
            self.finish(changed)
        }
    }

    override func serviceExtensionTimeWillExpire() {
        work?.cancel()
        finish()
    }

    private func finish(_ changed: UNNotificationContent? = nil) {
        gate.lock()
        let callback = handler
        let content = changed ?? original
        handler = nil
        gate.unlock()
        if let callback, let content { callback(content) }
    }
}
