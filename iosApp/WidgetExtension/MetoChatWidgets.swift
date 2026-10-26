import SwiftUI
import UIKit
import WidgetKit

// Two WidgetKit widgets (ADR 0049): "Chats" (avatar, name, unread count, tap to open) and
// "Latest message" (one message at a time, previous/next buttons, tap to open at that message).
// Both are a pure, offline view of WidgetSnapshotStore — no network and no Shared framework import.

private let metoAccent = Color(red: 0.416, green: 0.298, blue: 0.886)

// MARK: - Entries & providers

struct ChatsEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

struct MessagesEntry: TimelineEntry {
    let date: Date
    let snapshot: WidgetSnapshot?
}

private enum Sample {
    static let snapshot = WidgetSnapshot(
        signedIn: true,
        showPreviews: true,
        unreadTotal: 3,
        chats: [
            WidgetChat(conversationId: "c1", title: "Ada Lovelace", isGroup: false, unreadCount: 2,
                       subtitle: "See you tomorrow!", subtitleKind: "Text", avatarFileName: nil, initials: "AL"),
            WidgetChat(conversationId: "c2", title: "Team MetoChat", isGroup: true, unreadCount: 1,
                       subtitle: "Meto: Ship the widgets 🎉", subtitleKind: "Text", avatarFileName: nil, initials: "TM"),
        ],
        messages: [
            WidgetMessage(messageId: "m1", conversationId: "c2", chatTitle: "Team MetoChat", isGroup: true,
                          senderName: "Meto", senderInitials: "M", avatarFileName: nil,
                          text: "Ship the widgets 🎉", contentKind: "Text",
                          sentAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000), unreadCount: 1),
        ],
        updatedAtEpochMillis: Int64(Date().timeIntervalSince1970 * 1000),
    )
}

struct ChatsProvider: TimelineProvider {
    func placeholder(in context: Context) -> ChatsEntry {
        ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (ChatsEntry) -> Void) {
        completion(ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ChatsEntry>) -> Void) {
        let entry = ChatsEntry(date: Date(), snapshot: WidgetSnapshotStore.load())
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: Date()) ?? Date()
        completion(Timeline(entries: [entry], policy: .after(next)))
    }
}

struct MessagesProvider: TimelineProvider {
    func placeholder(in context: Context) -> MessagesEntry {
        MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot)
    }

    func getSnapshot(in context: Context, completion: @escaping (MessagesEntry) -> Void) {
        completion(MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load() ?? Sample.snapshot))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<MessagesEntry>) -> Void) {
        let entry = MessagesEntry(date: Date(), snapshot: WidgetSnapshotStore.load())
        let next = Calendar.current.date(byAdding: .minute, value: 15, to: Date()) ?? Date()
        completion(Timeline(entries: [entry], policy: .after(next)))
    }
}

// MARK: - Shared small views

private struct AvatarView: View {
    let image: UIImage?
    let initials: String
    var size: CGFloat = 38

    var body: some View {
        Group {
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                ZStack {
                    Circle().fill(metoAccent.opacity(0.16))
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

    var body: some View {
        if count > 0 {
            Text(count > 99 ? "99+" : "\(count)")
                .font(.caption2.bold())
                .foregroundStyle(.white)
                .padding(.horizontal, 8)
                .padding(.vertical, 3)
                .background(Capsule().fill(metoAccent))
        }
    }
}

private struct WidgetEmptyView: View {
    let message: String

    var body: some View {
        Link(destination: WidgetSnapshotStore.appURL) {
            VStack(spacing: 6) {
                Image(systemName: "bubble.left.and.bubble.right.fill")
                    .font(.title2)
                    .foregroundStyle(metoAccent)
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Text("Open MetoChat")
                    .font(.footnote.bold())
                    .foregroundStyle(metoAccent)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }
}

// MARK: - Chats widget

struct ChatsWidgetView: View {
    @Environment(\.widgetFamily) private var family
    let entry: ChatsEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Chats").font(.headline).foregroundStyle(metoAccent)
                Spacer()
                if let total = entry.snapshot?.unreadTotal, total > 0 {
                    Text("\(total) unread").font(.caption2).foregroundStyle(.secondary)
                }
            }
            if let snapshot = entry.snapshot, snapshot.signedIn, !snapshot.chats.isEmpty {
                ForEach(Array(snapshot.chats.prefix(maxRows))) { chat in
                    Link(destination: WidgetSnapshotStore.chatURL(conversationId: chat.conversationId)) {
                        HStack(spacing: 10) {
                            AvatarView(image: WidgetSnapshotStore.avatar(chat.avatarFileName), initials: chat.initials)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(chat.title).font(.subheadline.bold()).lineLimit(1)
                                Text(chat.subtitle ?? WidgetKind.label(chat.subtitleKind, showPreviews: snapshot.showPreviews))
                                    .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                            }
                            Spacer(minLength: 4)
                            UnreadBadge(count: chat.unreadCount)
                        }
                    }
                    .buttonStyle(.plain)
                }
                Spacer(minLength: 0)
            } else {
                WidgetEmptyView(message: entry.snapshot?.signedIn == false
                          ? "Open MetoChat to see your chats."
                          : "No chats yet.")
            }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .containerBackground(Color(uiColor: .secondarySystemBackground).opacity(0.55), for: .widget)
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
        StaticConfiguration(kind: kind, provider: ChatsProvider()) { entry in
            ChatsWidgetView(entry: entry)
        }
        .configurationDisplayName("Chats")
        .description("Your recent chats and how many messages arrived. Tap to open a chat.")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

// MARK: - Latest message widget

struct MessagesWidgetView: View {
    let entry: MessagesEntry

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text("Latest messages").font(.headline).foregroundStyle(metoAccent)
                Spacer()
                if let total = entry.snapshot?.unreadTotal, total > 0 {
                    Text("\(total) unread").font(.caption2).foregroundStyle(.secondary)
                }
            }

            if let snapshot = entry.snapshot, snapshot.signedIn, !snapshot.messages.isEmpty {
                let index = min(max(WidgetSnapshotStore.messageIndex(), 0), snapshot.messages.count - 1)
                let message = snapshot.messages[index]

                Link(destination: WidgetSnapshotStore.chatURL(conversationId: message.conversationId, messageId: message.messageId)) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 8) {
                            AvatarView(image: WidgetSnapshotStore.avatar(message.avatarFileName),
                                       initials: message.senderInitials, size: 30)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(message.senderName).font(.subheadline.bold()).lineLimit(1)
                                Text(shortTime(message.sentAtEpochMillis))
                                    .font(.caption2).foregroundStyle(.secondary)
                            }
                            Spacer()
                            UnreadBadge(count: message.unreadCount)
                        }
                        if message.isGroup {
                            Text(message.chatTitle).font(.caption2).foregroundStyle(metoAccent).lineLimit(1)
                        }
                        Text(message.text ?? WidgetKind.label(message.contentKind, showPreviews: snapshot.showPreviews))
                            .font(.body)
                            .lineLimit(3)
                            .foregroundStyle(message.text == nil ? .secondary : .primary)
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
                    Text("\(index + 1) of \(snapshot.messages.count)")
                        .font(.caption2).foregroundStyle(.secondary)
                    Spacer()
                    Button(intent: WidgetPageIntent(direction: 1)) {
                        Image(systemName: "chevron.down").font(.body.bold())
                    }
                    .disabled(index >= snapshot.messages.count - 1)
                }
                .buttonStyle(.borderless)
                .foregroundStyle(metoAccent)
            } else {
                WidgetEmptyView(message: entry.snapshot?.signedIn == false
                          ? "Open MetoChat to see your chats."
                          : "No messages yet.")
            }
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .containerBackground(Color(uiColor: .secondarySystemBackground).opacity(0.55), for: .widget)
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
        StaticConfiguration(kind: kind, provider: MessagesProvider()) { entry in
            MessagesWidgetView(entry: entry)
        }
        .configurationDisplayName("Latest message")
        .description("See the latest message from your chats, one at a time, and jump straight to it.")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}

// MARK: - Bundle

@main
struct MetoChatWidgetBundle: WidgetBundle {
    var body: some Widget {
        ChatsWidget()
        MessagesWidget()
    }
}
