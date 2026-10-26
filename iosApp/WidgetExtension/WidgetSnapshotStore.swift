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
    static let appGroup = "group.com.metoly.metochat"
    private static let directory = "metochat_widgets"
    private static let snapshotFile = "snapshot.json"
    private static let avatarsDirectory = "avatars"

    private static let pageIndexKey = "widget_message_index"
    private static let messageParam = "message" // WidgetContract.MESSAGE_PARAM

    private static var container: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: appGroup)
    }

    private static var root: URL? {
        container?.appendingPathComponent(directory, isDirectory: true)
    }

    static func load() -> WidgetSnapshot? {
        guard let url = root?.appendingPathComponent(snapshotFile),
              let data = try? Data(contentsOf: url) else { return nil }
        return try? JSONDecoder().decode(WidgetSnapshot.self, from: data)
    }

    /// Decodes one Base64 avatar file into an image; `nil` falls back to the initials placeholder.
    static func avatar(_ fileName: String?) -> UIImage? {
        guard let fileName,
              fileName.hasPrefix("avatar_"),
              fileName.hasSuffix(".img"),
              let url = root?
                .appendingPathComponent(avatarsDirectory, isDirectory: true)
                .appendingPathComponent(fileName),
              let text = try? String(contentsOf: url, encoding: .utf8),
              let data = Data(base64Encoded: text.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            return nil
        }
        return UIImage(data: data)
    }

    /// The per-widget message index, shared between the view and the previous/next AppIntent.
    static func messageIndex() -> Int {
        UserDefaults(suiteName: appGroup)?.integer(forKey: pageIndexKey) ?? 0
    }

    static func setMessageIndex(_ value: Int, count: Int) {
        let clamped = min(max(value, 0), max(count - 1, 0))
        UserDefaults(suiteName: appGroup)?.set(clamped, forKey: pageIndexKey)
    }

    /// A chat row opens its conversation; a message card also carries the id of the message to jump to.
    static func chatURL(conversationId: String, messageId: String? = nil) -> URL {
        var value = "metochat://chat/\(conversationId)"
        if let messageId { value += "?\(messageParam)=\(messageId)" }
        return URL(string: value) ?? URL(string: "metochat://")!
    }

    static var appURL: URL { URL(string: "metochat://")! }
}
