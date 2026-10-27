import AppIntents
import SwiftUI
import UIKit
import WidgetKit

// Per-widget options (ADR 0049 §7). WidgetKit's `AppIntentConfiguration` shows these as the
// "Edit Widget" form on the back of the widget, exactly like a professional messenger: choose the
// scope, hide previews on this widget only, keep only unread conversations and pick a colour scheme.
// They only ever FILTER the snapshot the Kotlin app published; nothing here invents data.

enum WidgetScopeAppEnum: String, AppEnum {
    case all
    case direct
    case groups
    case oneChat

    static var typeDisplayRepresentation = TypeDisplayRepresentation(name: "Show")
    static var caseDisplayRepresentations: [WidgetScopeAppEnum: DisplayRepresentation] = [
        .all: "All chats",
        .direct: "Direct chats",
        .groups: "Groups",
        .oneChat: "One selected chat",
    ]
}

/// One conversation offered by the "Edit Widget" form. Its options come from the app's own
/// snapshot in the App Group, so the list is always the chats the user can actually see.
struct WidgetChatEntity: AppEntity {
    static var typeDisplayRepresentation = TypeDisplayRepresentation(name: "Chat")
    static var defaultQuery = WidgetChatEntityQuery()

    let id: String
    let title: String

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(title)")
    }
}

struct WidgetChatEntityQuery: EntityQuery {
    private func all() -> [WidgetChatEntity] {
        (WidgetSnapshotStore.load()?.chats ?? []).map {
            WidgetChatEntity(id: $0.conversationId, title: $0.title)
        }
    }

    func entities(for identifiers: [WidgetChatEntity.ID]) async throws -> [WidgetChatEntity] {
        all().filter { identifiers.contains($0.id) }
    }

    func suggestedEntities() async throws -> [WidgetChatEntity] { all() }

    func defaultResult() async -> WidgetChatEntity? { all().first }
}

enum WidgetThemeAppEnum: String, AppEnum {
    case app
    case light
    case dark

    static var typeDisplayRepresentation = TypeDisplayRepresentation(name: "Colour scheme")
    static var caseDisplayRepresentations: [WidgetThemeAppEnum: DisplayRepresentation] = [
        .app: "Follow the app",
        .light: "Light",
        .dark: "Dark",
    ]
}

/// The configuration intent of both widgets. `perform()` is never used for a configuration intent,
/// but AppIntents requires it; it is a no-op that changes nothing on the device.
struct MetoChatWidgetIntent: WidgetConfigurationIntent {
    static var title: LocalizedStringResource = "MetoChat widget options"
    static var description = IntentDescription("Choose which chats and messages this widget shows.")

    @Parameter(title: "Show", default: .all)
    var scope: WidgetScopeAppEnum

    @Parameter(title: "Show message previews", default: true)
    var previews: Bool

    @Parameter(title: "Unread conversations only", default: false)
    var unreadOnly: Bool

    @Parameter(title: "Colour scheme", default: .app)
    var theme: WidgetThemeAppEnum

    @Parameter(title: "Chat")
    var chat: WidgetChatEntity?

    // `@Parameter` supplies the defaults; the optional entity starts as `nil` (SwiftLee pattern).
    init() {}

    func perform() async throws -> some IntentResult { .result() }
}

/// A plain, `Codable`-free value passed from the timeline provider to the SwiftUI view.
struct WidgetOptions {
    let scope: WidgetScopeAppEnum
    let previews: Bool
    let unreadOnly: Bool
    let theme: WidgetThemeAppEnum
    let conversationId: String?

    init(_ intent: MetoChatWidgetIntent) {
        scope = intent.scope == .oneChat && intent.chat == nil ? .all : intent.scope
        previews = intent.previews
        unreadOnly = intent.unreadOnly
        theme = intent.theme
        conversationId = intent.chat?.id
    }

    static let standard = WidgetOptions(MetoChatWidgetIntent())

    func chats(_ snapshot: WidgetSnapshot) -> [WidgetChat] {
        snapshot.chats.filter { chat in
            let scopeMatches: Bool
            switch scope {
            case .all: scopeMatches = true
            case .direct: scopeMatches = !chat.isGroup
            case .groups: scopeMatches = chat.isGroup
            case .oneChat: scopeMatches = chat.conversationId == conversationId
            }
            return scopeMatches && (!unreadOnly || chat.unreadCount > 0)
        }
    }

    func messages(_ snapshot: WidgetSnapshot) -> [WidgetMessage] {
        snapshot.messages.filter { message in
            let scopeMatches: Bool
            switch scope {
            case .all: scopeMatches = true
            case .direct: scopeMatches = !message.isGroup
            case .groups: scopeMatches = message.isGroup
            case .oneChat: scopeMatches = message.conversationId == conversationId
            }
            return scopeMatches && (!unreadOnly || message.unreadCount > 0)
        }
    }

    func showsPreviews(_ snapshot: WidgetSnapshot) -> Bool {
        snapshot.showPreviews && previews
    }

    /// `nil` means "follow the OS" (the app itself follows the system theme).
    func forcedDark(_ snapshot: WidgetSnapshot?) -> Bool? {
        switch theme {
        case .light: return false
        case .dark: return true
        case .app: return snapshot?.darkTheme
        }
    }
}

/// Resolved colours, so an app-wide dark preference (or this widget's override) is honoured even
/// when the OS is in light mode (ADR 0035, Y1).
struct WidgetPalette {
    let dark: Bool
    let accent = Color(red: 0.416, green: 0.298, blue: 0.886)

    var background: Color { Color(uiColor: dark ? UIColor(white: 0.07, alpha: 1) : .systemBackground) }
    var primary: Color { dark ? .white : Color(uiColor: .label) }
    var secondary: Color { dark ? Color.white.opacity(0.65) : Color(uiColor: .secondaryLabel) }
    var placeholder: Color { accent.opacity(dark ? 0.32 : 0.16) }
    var badgeBackground: Color { accent }

    static func resolve(options: WidgetOptions, snapshot: WidgetSnapshot?, systemDark: Bool) -> WidgetPalette {
        WidgetPalette(dark: options.forcedDark(snapshot) ?? systemDark)
    }
}
