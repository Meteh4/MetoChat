import AppIntents
import WidgetKit

/// Interactive previous/next control of the "Latest message" widget (ADR 0049 §4, iOS 17+).
/// It moves a shared index and asks WidgetKit to rebuild the timeline; the view then shows exactly
/// one message at that index. A WidgetKit view cannot scroll a pager, so discrete buttons are the
/// platform's equivalent of the "swipe up/down to see the previous and next message" request.
struct WidgetPageIntent: AppIntent {
    static var title: LocalizedStringResource = "Show another message"

    @Parameter(title: "Direction")
    var direction: Int

    init() { direction = 0 }

    init(direction: Int) {
        self.direction = direction
    }

    func perform() async throws -> some IntentResult {
        let snapshot = WidgetSnapshotStore.load()
        let count = max(snapshot?.messages.count ?? 1, 1)
        let current = WidgetSnapshotStore.messageIndex()
        WidgetSnapshotStore.setMessageIndex(current + direction, count: count)
        WidgetCenter.shared.reloadTimelines(ofKind: "MessagesWidget")
        return .result()
    }
}
