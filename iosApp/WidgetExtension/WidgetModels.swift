import Foundation

// The Swift mirror of the Kotlin `WidgetSnapshot` payload (core:model/widget, ADR 0049 §2).
// Property names intentionally match the JSON keys produced by kotlinx.serialization with
// `encodeDefaults = true`, so `JSONDecoder` needs no CodingKeys for the non-optional fields. UI copy
// is English (R-LANG-3), spelled as literals here like the rest of the app's Swift shell — the
// shared payload carries data and semantic kind keys, never localised text.
//
// Optional / new keys use `decodeIfPresent`: a widget installed before an app upgrade must still be
// able to read a snapshot written by an older app (ADR 0049 §2).

struct WidgetSnapshot: Decodable {
    let signedIn: Bool
    let showPreviews: Bool
    /// The app's theme preference (ADR 0035): forced dark/light, or `nil` to follow the OS.
    let darkTheme: Bool?
    let unreadTotal: Int
    let chats: [WidgetChat]
    let messages: [WidgetMessage]
    let updatedAtEpochMillis: Int64

    init(
        signedIn: Bool,
        showPreviews: Bool,
        darkTheme: Bool? = nil,
        unreadTotal: Int,
        chats: [WidgetChat],
        messages: [WidgetMessage],
        updatedAtEpochMillis: Int64
    ) {
        self.signedIn = signedIn
        self.showPreviews = showPreviews
        self.darkTheme = darkTheme
        self.unreadTotal = unreadTotal
        self.chats = chats
        self.messages = messages
        self.updatedAtEpochMillis = updatedAtEpochMillis
    }

    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: Keys.self)
        signedIn = try values.decode(Bool.self, forKey: .signedIn)
        showPreviews = try values.decode(Bool.self, forKey: .showPreviews)
        darkTheme = try values.decodeIfPresent(Bool.self, forKey: .darkTheme)
        unreadTotal = try values.decodeIfPresent(Int.self, forKey: .unreadTotal) ?? 0
        chats = try values.decodeIfPresent([WidgetChat].self, forKey: .chats) ?? []
        messages = try values.decodeIfPresent([WidgetMessage].self, forKey: .messages) ?? []
        updatedAtEpochMillis = try values.decodeIfPresent(Int64.self, forKey: .updatedAtEpochMillis) ?? 0
    }

    private enum Keys: String, CodingKey {
        case signedIn, showPreviews, darkTheme, unreadTotal, chats, messages, updatedAtEpochMillis
    }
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
        case "Encrypted": return "New message" // Missing/untrusted key is a normal private fallback.
        case "Text": return "New message"
        default: return "Message"
        }
    }
}
