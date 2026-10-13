import GoogleSignIn
import Shared
import SwiftUI

@main
struct iOSApp: App {
    /// Receives the APNs device token; shared with `PushBridge`, which Kotlin holds (see `Push/`).
    @UIApplicationDelegateAdaptor(PushAppDelegate.self) private var pushAppDelegate

    init() {
        // Native Google / Apple sign-in, Core Location and push notifications are implemented in
        // Swift and injected into Kotlin.
        IosKoinInitializerKt.doInitKoin(
            nativeSignIn: NativeSignInBridge(),
            location: LocationBridge(),
            push: PushBridge.shared
        )
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in
                    // Google Sign-In redirect (com.googleusercontent.apps.<id>:/...), if it ever arrives as a URL.
                    if GIDSignIn.sharedInstance.handle(url) { return }
                    // Supabase auth callbacks (browser OAuth fallback, email links): metochat://auth-callback
                    DeepLinksKt.handleDeepLink(url: url.absoluteString)
                }
        }
    }
}
