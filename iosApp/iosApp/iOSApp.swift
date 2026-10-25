import GoogleSignIn
import Shared
import SwiftUI

@main
struct iOSApp: App {
    /// Receives the APNs device token; shared with `PushBridge`, which Kotlin holds (see `Push/`).
    @UIApplicationDelegateAdaptor(PushAppDelegate.self) private var pushAppDelegate
    @Environment(\.scenePhase) private var scenePhase
    @State private var shareError = false

    init() {
        // Native Google / Apple sign-in, Core Location, push notifications and the AVFoundation
        // QR scanner are implemented in Swift and injected into Kotlin.
        IosKoinInitializerKt.doInitKoin(
            nativeSignIn: NativeSignInBridge(),
            location: LocationBridge(),
            push: PushBridge.shared,
            qrScanner: QrCodeScannerBridge()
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
                    // Google Sign-In redirect (com.googleusercontent.apps.<id>:/...), if it ever arrives as a URL.
                    if GIDSignIn.sharedInstance.handle(url) { return }
                    // Supabase auth callbacks (browser OAuth fallback, email links): metochat://auth-callback
                    DeepLinksKt.handleDeepLink(url: url.absoluteString)
                }
                .onChange(of: scenePhase) { _, phase in
                    if phase == .active { consumePendingShare() }
                }
        }
    }

    private func consumePendingShare() {
        guard let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.com.metoly.metochat") else { return }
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
