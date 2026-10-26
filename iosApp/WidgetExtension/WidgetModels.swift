import Foundation

// The Swift mirror of the Kotlin `WidgetSnapshot` payload (core:model/widget, ADR 0049 §2).
// Property names intentionally match the JSON keys produced by kotlinx.serialization with
// `encodeDefaults = true`, so `JSONDecoder` needs no CodingKeys. UI copy is English (R-LANG-3),
// spelled as literals here like the rest of the app's Swift shell — the shared payload carries
// data and semantic kind keys, never localised text.

struct WidgetSnapshot: Decodable {
    let signedIn: Bool
    let showPreviews: Bool
    let unreadTotal: Int
    let chats: [WidgetChat]
    let messages: [WidgetMessage]
    let updatedAtEpochMillis: Int64
}

struct WidgetChat: Decodable, Identifiable {
    let conversationId: String
    let title: String
    let isGroup: Bool
    let unreadCount: Int
    let subtitle: String?
    let subtitleKind: String
    let avatarFileName: String?
    let initials: String

    var id: String { conversationId }
}

struct WidgetMessage: Decodable, Identifiable {
    let messageId: String
    let conversationId: String
    let chatTitle: String
    let isGroup: Bool
    let senderName: String
    let senderInitials: String
    let avatarFileName: String?
    let text: String?
    let contentKind: String
    let sentAtEpochMillis: Int64
    let unreadCount: Int

    var id: String { messageId }
}

/// English labels for messages without text, or when the user turned previews off (ADR 0049 §6).
enum WidgetKind {
    static func label(_ kind: String, showPreviews: Bool) -> String {
        // An empty chat has no message to preview at all, whatever the preview switch says.
        if kind == "None" { return "No messages yet" }
        if !showPreviews { return "New message" }
        switch kind {
        case "Photo": return "Photo"
        case "Photos": return "Photos"
        case "Video": return "Video"
        case "Voice": return "Voice message"
        case "Audio": return "Audio"
        case "Document": return "Document"
        case "Location": return "Location"
        case "Poll": return "Poll"
        case "Sticker": return "Sticker"
        case "Encrypted": return "Encrypted message"
        case "Text": return "New message"
        default: return "Message"
        }
    }
}
