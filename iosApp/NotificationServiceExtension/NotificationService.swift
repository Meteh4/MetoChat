import Foundation
import UserNotifications

/// APNs alert mutator. The original generic alert is kept until the preview setting is confirmed
/// on the server AND (for photos) the small attachment succeeds. iOS timeouts, a missing session
/// snapshot, disabled previews and all failures deliver that original alert exactly once.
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
        let type = request.content.userInfo["type"] as? String
        guard type == "message" || type == "mention",
              let previewText = nonEmpty(request.content.userInfo["preview"]) else {
            finish()
            return
        }
        work = Task { [weak self] in
            guard let self else { return }
            guard let snapshot = NotificationSnapshotStore.read(),
                  await NotificationPreviewPermission.confirmed(snapshot),
                  !Task.isCancelled else {
                self.finish()
                return
            }
            var attachment: UNNotificationAttachment?
            if let path = nonEmpty(request.content.userInfo["attachment_path"]) {
                // Do not reveal a caption as a partial preview of a failed photo.
                let isSticker = request.content.userInfo["message_kind"] as? String == "sticker"
                attachment = await NotificationPhoto.attachment(path: path,
                                                                 isSticker: isSticker,
                                                                 snapshot: snapshot)
                guard attachment != nil else { self.finish(); return }
            }
            guard !Task.isCancelled,
                  let changed = request.content.mutableCopy() as? UNMutableNotificationContent else {
                self.finish()
                return
            }
            let sender = nonEmpty(request.content.userInfo["sender_name"]) ?? "Someone"
            changed.body = request.content.userInfo["conversation_kind"] as? String == "group"
                ? "\(sender): \(previewText)" : previewText
            if let attachment { changed.attachments = [attachment] }
            self.finish(changed)
        }
    }

    override func serviceExtensionTimeWillExpire() {
        work?.cancel()
        finish()
    }

    private func nonEmpty(_ value: Any?) -> String? {
        guard let text = value as? String, !text.isEmpty else { return nil }
        return text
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
