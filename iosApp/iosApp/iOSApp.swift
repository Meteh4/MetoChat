import GoogleSignIn
import Shared
import SwiftUI
import WidgetKit

@main
struct iOSApp: App {
    /// Receives the APNs device token; shared with `PushBridge`, which Kotlin holds (see `Push/`).
    @UIApplicationDelegateAdaptor(PushAppDelegate.self) private var pushAppDelegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var shareError = false

    init() {
        // Load the UniFFI-backed Rust core before dependency injection. Failure is retained as a
        // typed Error and never redirects MLS operations to a legacy cipher.
        let mlsCoreReady = IosMlsCoreBootstrapRuntime.initialize()
        assert(mlsCoreReady, "MLS core bootstrap failed; inspect IosMlsCoreBootstrapRuntime.failure")

        // Native Google / Apple sign-in, Core Location, push notifications and the AVFoundation
        // QR scanner are implemented in Swift and injected into Kotlin.
        IosKoinInitializerKt.doInitKoin(
            nativeSignIn: NativeSignInBridge(),
            location: LocationBridge(),
            push: PushBridge.shared,
            qrScanner: QrCodeScannerBridge(),
            widget: WidgetBridge(),
            notificationSnapshot: NotificationSnapshotBridge()
        )
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .task { consumePendingShare() }
                .alert(Locale.current.language.languageCode?.identifier == "tr" ? "Paylaşılan içerik açılamadı" : "Could not open shared content",
                       isPresented: $shareError) { Button("OK", role: .cancel) {} }
                .onOpenURL { url in
                    if url.scheme == "metochat", url.host == "incoming-share" {
                        consumePendingShare()
                        return
                    }
                    // A widget's "open the app" shortcut (no host) only needs to bring the app to
                    // the front; it is not a navigation or auth deep link (ADR 0049 §5).
                    if url.scheme == "metochat", url.host == nil { return }
                    // Google Sign-In redirect (com.googleusercontent.apps.<id>:/...), if it ever arrives as a URL.
                    if GIDSignIn.sharedInstance.handle(url) { return }
                    // Supabase auth callbacks (browser OAuth fallback, email links): metochat://auth-callback
                    DeepLinksKt.handleDeepLink(url: url.absoluteString)
                }
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active { consumePendingShare() }
                    // The Kotlin publisher writes the widget snapshot into the App Group while the
                    // app runs; WidgetKit cannot be reached from Kotlin/Native, so ask it to re-read
                    // that file whenever the app is shown or the user goes home to look at a widget
                    // (ADR 0049 §2). WidgetKit also reloads on its own 15-minute timeline.
                    if phase == .active || phase == .background {
                        WidgetCenter.shared.reloadAllTimelines()
                    }
                }
        }
    }

    private func consumePendingShare() {
        guard let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.com.metoly.metochat.Metochat") else { return }
        let manifests = (try? FileManager.default.contentsOfDirectory(at: container, includingPropertiesForKeys: nil)) ?? []
        for pending in manifests.filter({ $0.lastPathComponent.hasPrefix("pending-") && $0.pathExtension == "json" }).sorted(by: {
            let a = (try? $0.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast
            let b = (try? $1.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast
            return a < b
        }) {
            guard let data = try? Data(contentsOf: pending), let json = String(data: data, encoding: .utf8) else { continue }
            // Keep the receipt until the chat confirms staging, or the user explicitly cancels.
            if !IncomingSharesKt.receiveIncomingShare(json: json) {
                shareError = true
                let invalid = container.appendingPathComponent("invalid-" + pending.lastPathComponent)
                try? FileManager.default.moveItem(at: pending, to: invalid)
            }
        }
    }
}
