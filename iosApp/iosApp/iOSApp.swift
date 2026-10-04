import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        KoinInitializerKt.doInitKoin()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                // Supabase auth callbacks (OAuth, email links): metochat://auth-callback
                .onOpenURL { url in
                    DeepLinksKt.handleDeepLink(url: url.absoluteString)
                }
        }
    }
}
