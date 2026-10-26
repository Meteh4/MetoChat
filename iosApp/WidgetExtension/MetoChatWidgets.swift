import AppIntents
import SwiftUI
import UIKit
import WidgetKit

// Two configurable WidgetKit widgets (ADR 0049): "Chats" (avatar, name, unread count, tap to open)
// and "Latest message" (one message at a time, previous/next buttons, tap to open at that message).
// Both are a pure, offline view of WidgetSnapshotStore — no network and no Shared framework import.
// iOS 17+ interactive/configurable widgets; the deployment target is 18.2.

private let metoAccent = Color(red: 0.416, green: 0.298, blue: 0.886)

// MARK: - Entries & providers

struct ChatsEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    let options: WidgetOptions
}

struct MessagesEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
    let options: WidgetOptions
}

private enum Sample {
    static let snapshot = WidgetSnapshot(
        signedIn: true,
        showPreviews: true,
        darkTheme: nil,
        unreadTotal: 3,
        chats: [
            WidgetChat(conversationId: "c1", title: "Ada Lovelace", isGroup: false, unreadCount: 2,
                       subtitle: "See you tomorrow!", subtitleKind: "Text", avatarFileName: nil, initials: "AL"),
            WidgetChat(conversationId: "c2", title: "Team MetoChat", isGroup: true, unreadCount: 1,
                       subtitle: "Meto: Ship the widgets", subtitleKind: "Text", avatarFileName: nil, initials: "TM"),
        ],
        messages: [
            WidgetMessage(messageId: "m1", conversationId: "c2", chatTitle: "Team MetoChat", isGroup: true,
                          senderName: "Meto", senderInitials: "M", avatarFileName: nil,
                          text: "Ship the widgets", contentKind: "Text",
                          sentAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000), unreadCount: 1),
        ],
        updatedAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000),
    )
}

private func nextReload() -> Date {
    Calendar.current.date(byAdding: .minute, value: 15, to: Date()) ?? Date()
}

struct ChatsProvider: AppIntentTimelineProvider {
    typealias Intent = MetoChatWidgetIntent
    typealias Entry = ChatsEntry

    func placeholder(in context: Context) -> ChatsEntry {
        ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot, options: .standard)
    }

    func snapshot(for configuration: MetoChatWidgetIntent, in context: Context) async -> ChatsEntry {
        ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot,
                   options: WidgetOptions(configuration))
    }

    func timeline(for configuration: MetoChatWidgetIntent, in context: Context) async -> Timeline<ChatsEntry> {
        let entry = ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load(),
                               options: WidgetOptions(configuration))
        return Timeline(entries: [entry], policy: .after(nextReload()))
    }
}

struct MessagesProvider: AppIntentTimelineProvider {
    typealias Intent = MetoChatWidgetIntent
    typealias Entry = MessagesEntry

    func placeholder(in context: Context) -> MessagesEntry {
        MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot, options: .standard)
    }

    func snapshot(for configuration: MetoChatWidgetIntent, in context: Context) async -> MessagesEntry {
        MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot,
                      options: WidgetOptions(configuration))
    }

    func timeline(for configuration: MetoChatWidgetIntent, in context: Context) async -> Timeline<MessagesEntry> {
        let entry = MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load(),
                                  options: WidgetOptions(configuration))
        return Timeline(entries: [entry], policy: .after(nextReload()))
    }
}

// MARK: - Shared small views

private struct AvatarView: View {
    let image: UIImage?
    let initials: String
    let palette: WidgetPalette
    var size: CGFloat = 38

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                ZStack {
                    Circle().fill(palette.placeholder)
                    Text(initials)
                        .font(.system(size: size * 0.38, weight: .bold))
                        .foregroundStyle(metoAccent)
                }
            }
        }
        .frame(width: size, height: size)
        .clipShape(Circle())
    }
}

private struct UnreadBadge: View {
    let count: Int
    let palette: WidgetPalette

    var body: some View {
        if count > 0 {
            Text(count > 99 ? "99+" : "\(count)")
                .font(.caption2.bold())
                .foregroundStyle(.white)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(Capsule().fill(palette.badgeBackground))
        }
    }
}

private struct WidgetEmptyView: View {
    let message: String
    let palette: WidgetPalette

    var body: some View {
        Link(destination: WidgetSnapshotStore.appURL) {
            VStack(spacing: 6) {
                Image(systemName: "bubble.left.and.bubble.right.fill")
                    .font(.title2)
                    .foregroundStyle(metoAccent)
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(palette.secondary)
                    .multilineTextAlignment(.center)
                Text("Open MetoChat")
                    .font(.footnote.bold())
                    .foregroundStyle(metoAccent)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}

/// Distinguishes "never published" from "signed out" (K2).
private func emptyMessage(_ snapshot: WidgetSnapshot?, noData: String) -> String {
    if snapshot == nil { return "Open MetoChat once to set up your widgets." }
    if snapshot?.signedIn == false { return "Open MetoChat to see your chats." }
    return noData
}

// MARK: - Chats widget

struct ChatsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme
    let entry: ChatsEntry

    private var palette: WidgetPalette {
        WidgetPalette.resolve(options: entry.options, snapshot: entry.snapshot,
                              systemDark: colorScheme == .dark)
    }

    var body: some View {
        let colors = palette
        return Group {
            if family == .accessoryRectangular {
                accessoryContent(colors)
            } else if let snapshot = entry.snapshot, snapshot.signedIn {
                let chats = entry.options.chats(snapshot)
                if chats.isEmpty {
                    WidgetEmptyView(message: emptyMessage(snapshot, noData: "No chats match this widget."),
                                    palette: colors)
                } else {
                    systemContent(snapshot, chats, colors)
                }
            } else {
                WidgetEmptyView(message: emptyMessage(entry.snapshot, noData: "No chats yet."), palette: colors)
            }
        }
        .padding(family == .accessoryRectangular ? 2 : 14)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .containerBackground(colors.background, for: .widget)
    }

    @ViewBuilder
    private func systemContent(_ snapshot: WidgetSnapshot, _ chats: [WidgetChat], _ colors: WidgetPalette) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Chats").font(.headline).foregroundStyle(metoAccent)
                Spacer()
                let total = chats.reduce(0) { $0 + max($1.unreadCount, 0) }
                if total > 0 {
                    Text("\(total) unread").font(.caption2).foregroundStyle(colors.secondary)
                }
            }
            ForEach(Array(chats.prefix(maxRows))) { chat in
                Link(destination: WidgetSnapshotStore.chatURL(conversationId: chat.conversationId)) {
                    HStack(spacing: 10) {
                        AvatarView(image: WidgetSnapshotStore.avatar(chat.avatarFileName),
                                   initials: chat.initials, palette: colors)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(chat.title).font(.subheadline.bold()).lineLimit(1)
                                .foregroundStyle(colors.primary)
                            Text(chat.subtitle?.nonEmptyIfAllowed(entry.options.showsPreviews(snapshot))
                                 ?? WidgetKind.label(chat.subtitleKind,
                                                     showPreviews: entry.options.showsPreviews(snapshot)))
                                .font(.caption).foregroundStyle(colors.secondary).lineLimit(1)
                        }
                        Spacer(minLength: 4)
                        UnreadBadge(count: chat.unreadCount, palette: colors)
                    }
                }
                .buttonStyle(.plain)
            }
            Spacer(minLength: 0)
        }
    }

    /// iOS lock-screen accessory: one line with the top chat and its unread count.
    @ViewBuilder
    private func accessoryContent(_ colors: WidgetPalette) -> some View {
        let chats = entry.snapshot.map(entry.options.chats) ?? []
        let first = chats.first
        Link(destination: WidgetSnapshotStore.chatURL(conversationId: first?.conversationId ?? "")) {
            HStack(spacing: 6) {
                Image(systemName: "bubble.left.and.bubble.right.fill").foregroundStyle(metoAccent)
                Text(first?.title ?? "MetoChat").font(.footnote.bold()).lineLimit(1)
                Spacer(minLength: 2)
                if let unread = first?.unreadCount, unread > 0 {
                    Text("\(unread)").font(.footnote.bold())
                }
            }
            .foregroundStyle(colors.primary)
        }
        .buttonStyle(.plain)
    }

    private var maxRows: Int {
        switch family {
        case .systemLarge: return 6
        case .systemMedium: return 3
        default: return 2
        }
    }
}

struct ChatsWidget: Widget {
    let kind = "ChatsWidget"

    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: kind, intent: MetoChatWidgetIntent.self, provider: ChatsProvider()) { entry in
            ChatsWidgetView(entry: entry)
        }
        .configurationDisplayName("Chats")
        .description("Your recent chats and how many messages arrived. Tap to open a chat.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryRectangular])
    }
}

// MARK: - Latest message widget

struct MessagesWidgetView: View {
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme
    let entry: MessagesEntry

    private var palette: WidgetPalette {
        WidgetPalette.resolve(options: entry.options, snapshot: entry.snapshot,
                              systemDark: colorScheme == .dark)
    }

    var body: some View {
        let colors = palette
        return Group {
            if family == .accessoryRectangular {
                accessoryContent(colors)
            } else if let snapshot = entry.snapshot, snapshot.signedIn {
                let messages = entry.options.messages(snapshot)
                if messages.isEmpty {
                    WidgetEmptyView(message: emptyMessage(snapshot, noData: "No messages match this widget."),
                                    palette: colors)
                } else {
                    systemContent(snapshot, messages, colors)
                }
            } else {
                WidgetEmptyView(message: emptyMessage(entry.snapshot, noData: "No messages yet."), palette: colors)
            }
        }
        .padding(family == .accessoryRectangular ? 2 : 14)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .containerBackground(colors.background, for: .widget)
    }

    @ViewBuilder
    private func systemContent(_ snapshot: WidgetSnapshot, _ messages: [WidgetMessage],
                               _ colors: WidgetPalette) -> some View {
        let index = min(max(WidgetSnapshotStore.messageIndex(), 0), messages.count - 1)
        let message = messages[index]
        let showPreviews = entry.options.showsPreviews(snapshot)
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Latest messages").font(.headline).foregroundStyle(metoAccent)
                Spacer()
                if snapshot.unreadTotal > 0 {
                    Text("\(snapshot.unreadTotal) unread").font(.caption2).foregroundStyle(colors.secondary)
                }
            }

            Link(destination: WidgetSnapshotStore.chatURL(conversationId: message.conversationId,
                                                          messageId: message.messageId)) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 8) {
                        AvatarView(image: WidgetSnapshotStore.avatar(message.avatarFileName),
                                   initials: message.senderInitials, palette: colors, size: 30)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(message.senderName).font(.subheadline.bold()).lineLimit(1)
                            Text(shortTime(message.sentAtEpochMillis))
                                .font(.caption2).foregroundStyle(colors.secondary)
                        }
                        .foregroundStyle(colors.primary)
                        Spacer()
                        UnreadBadge(count: message.unreadCount, palette: colors)
                    }
                    if message.isGroup {
                        Text(message.chatTitle).font(.caption2).foregroundStyle(metoAccent).lineLimit(1)
                    }
                    Text(message.text?.nonEmptyIfAllowed(showPreviews)
                         ?? WidgetKind.label(message.contentKind, showPreviews: showPreviews))
                        .font(.body)
                        .lineLimit(3)
                        .foregroundStyle(message.text == nil || !showPreviews ? colors.secondary : colors.primary)
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .buttonStyle(.plain)

            HStack {
                Button(intent: WidgetPageIntent(direction: -1)) {
                    Image(systemName: "chevron.up").font(.body.bold())
                }
                .disabled(index == 0)
                Spacer()
                Text("\(index + 1) of \(messages.count)")
                    .font(.caption2).foregroundStyle(colors.secondary)
                Spacer()
                Button(intent: WidgetPageIntent(direction: 1)) {
                    Image(systemName: "chevron.down").font(.body.bold())
                }
                .disabled(index >= messages.count - 1)
            }
            .buttonStyle(.borderless)
            .foregroundStyle(metoAccent)
        }
    }

    /// iOS lock-screen accessory: the newest message, no interactive buttons (WidgetKit limit).
    @ViewBuilder
    private func accessoryContent(_ colors: WidgetPalette) -> some View {
        let messages = entry.snapshot.map(entry.options.messages) ?? []
        let message = messages.first
        let showPreviews = entry.snapshot.map(entry.options.showsPreviews) ?? false
        Link(destination: WidgetSnapshotStore.chatURL(conversationId: message?.conversationId ?? "",
                                                      messageId: message?.messageId)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(message?.senderName ?? "MetoChat").font(.footnote.bold()).lineLimit(1)
                // A lock-screen widget must honour the preview switch too (ADR 0049 §6).
                Text(message?.text?.nonEmptyIfAllowed(showPreviews)
                     ?? WidgetKind.label(message?.contentKind ?? "None", showPreviews: showPreviews))
                    .font(.footnote).lineLimit(2)
            }
            .foregroundStyle(colors.primary)
        }
        .buttonStyle(.plain)
    }

    private func shortTime(_ millis: Int64) -> String {
        let date = Date(timeIntervalSince1970: Double(millis) / 1000.0)
        let formatter = DateFormatter()
        formatter.timeStyle = .short
        formatter.dateStyle = .none
        return formatter.string(from: date)
    }
}

struct MessagesWidget: Widget {
    let kind = "MessagesWidget"

    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: kind, intent: MetoChatWidgetIntent.self, provider: MessagesProvider()) { entry in
            MessagesWidgetView(entry: entry)
        }
        .configurationDisplayName("Latest message")
        .description("See the latest message from your chats, one at a time, and jump straight to it.")
        .supportedFamilies([.systemMedium, .systemLarge, .accessoryRectangular])
    }
}

// MARK: - Helpers & bundle

private extension String {
    /// Hides a plaintext body when the app's or this widget's preview switch is off (ADR 0049 §6).
    func nonEmptyIfAllowed(_ allowed: Bool) -> String? {
        guard allowed, !trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return self
    }
}

@main
struct MetoChatWidgetBundle: WidgetBundle {
    var body: some Widget {
        ChatsWidget()
        MessagesWidget()
    }
}
