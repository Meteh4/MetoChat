import Foundation
import UIKit

/// Reads the snapshot the Kotlin app published into the shared App Group container (ADR 0049 §2).
///
/// These literals mirror `WidgetContract` in `core:model/widget` and Kotlin's
/// `IosWidgetSnapshotSink`; they cannot be imported from the `Shared` framework, so a comment on
/// both sides is the contract. A widget never touches the network, the database or the session —
/// it only reads these app-private files, which is why it also works offline.
enum WidgetSnapshotStore {

    // Keep in sync with WidgetContract.APP_GROUP_ID / IosWidgetSnapshotSink (ADR 0049 §2).
    static let appGroup = "group.com.metoly.metochat.Metochat"
    private static let directory = "metochat_widgets"
    private static let snapshotFile = "snapshot.json"
    private static let avatarsDirectory = "avatars"

    // Keep in sync with WidgetContract.CHAT_DEEP_LINK_PREFIX / MESSAGE_PARAM (ADR 0049 §5).
    private static let chatPrefix = "metochat://chat/"
    private static let messageParam = "message"

    private static let pageIndexKey = "widget_message_index"
    private static let avatarCache = NSCache<NSString, UIImage>()
    private static let maxAvatarBytes = 512 * 1024 // WidgetContract.MAX_AVATAR_BYTES
    private static let avatarPixels: CGFloat = 96

    private static var container: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
    }

    private static var root: URL? {
        container?.appendingPathComponent(directory, isDirectory: true)
    }

    /// `nil` means the app has never published a snapshot; `signedIn == false` is a real state.
    static func load() -> WidgetSnapshot? {
        guard let url = root?.appendingPathComponent(snapshotFile),
              let data = try? Data(contentsOf: url), data.count <= 2_000_000 else { return nil }
        if let opened = WidgetSnapshotProtection.open(data) {
            return try? JSONDecoder().decode(WidgetSnapshot.self, from: opened)
        }
        // Migration / sign-out: a plaintext snapshot may only be an EMPTY signed-out marker.
        // Never show a legacy signed-in App Group file, even if a previous app wrote it there.
        guard let signedOut = try? JSONDecoder().decode(WidgetSnapshot.self, from: data),
              !signedOut.signedIn, signedOut.chats.isEmpty, signedOut.messages.isEmpty else { return nil }
        return signedOut
    }

    /// Decodes one Base64 avatar file into a small square image; `nil` falls back to initials.
    /// Only `avatar_<hex>.img` names are accepted, so a crafted snapshot cannot make the widget
    /// read an arbitrary path inside the App Group container. Images are downsampled and cached.
    static func avatar(_ fileName: String?) -> UIImage? {
        guard let fileName,
              fileName.range(of: "^avatar_[0-9a-f]+\\.img$", options: .regularExpression) != nil,
              let url = root?
                .appendingPathComponent(avatarsDirectory, isDirectory: true)
                .appendingPathComponent(fileName),
              let attributes = try? FileManager.default.attributesOfItem(atPath: url.path),
              let modified = attributes[.modificationDate] as? Date,
              let text = try? String(contentsOf: url, encoding: .utf8),
              let data = Data(base64Encoded: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              data.count <= maxAvatarBytes,
              let original = UIImage(data: data) else {
            return nil
        }
        let key = "\(fileName)-\(modified.timeIntervalSince1970)" as NSString
        if let cached = avatarCache.object(forKey: key) { return cached }
        let side = min(original.size.width, original.size.height)
        guard side > 0 else { return nil }
        let scale = min(1, avatarPixels / side)
        let size = CGSize(width: max(1, original.size.width * scale), height: max(1, original.size.height * scale))
        let renderer = UIGraphicsImageRenderer(size: size)
        let scaled = renderer.image { _ in original.draw(in: CGRect(origin: .zero, size: size)) }
        avatarCache.setObject(scaled, forKey: key)
        return scaled
    }

    /// The per-widget message index, shared between the view and the previous/next AppIntent.
    static func messageIndex() -> Int {
        max(UserDefaults(suiteName: appGroup)?.integer(forKey: pageIndexKey) ?? 0, 0)
    }

    static func setMessageIndex(_ value: Int, count: Int) {
        let clamped = min(max(value, 0), max(count - 1, 0))
        UserDefaults(suiteName: appGroup)?.set(clamped, forKey: pageIndexKey)
    }

    /// A chat row opens its conversation; a message card also carries the id of the message to jump to.
    static func chatURL(conversationId: String, messageId: String? = nil) -> URL {
        var value = "\(chatPrefix)\(conversationId)"
        if let messageId { value += "?\(messageParam)=\(messageId)" }
        return URL(string: value) ?? appURL
    }

    static var appURL: URL {
        URL(string: "metochat://") ?? URL(fileURLWithPath: "")
    }
}
