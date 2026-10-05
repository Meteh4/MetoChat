import Foundation
import GoogleSignIn
import Shared

/// Swift implementation of the Kotlin `IosNativeSignInBridge` (see `:shared` iosMain).
///
/// - Google: GoogleSignIn SDK (Swift Package `GoogleSignIn-iOS`), configured by `GIDClientID`
///   in Info.plist, which comes from `GOOGLE_IOS_CLIENT_ID_PREFIX` in `Configuration/Local.xcconfig`.
/// - Apple: AuthenticationServices, enabled by `METO_NATIVE_APPLE_SIGN_IN = YES` (adds the
///   "Sign in with Apple" entitlement; requires a paid Apple Developer Program team).
///
/// When a provider is not configured, Kotlin falls back to the browser OAuth flow automatically.
final class NativeSignInBridge: NSObject, IosNativeSignInBridge {

    private static let googleClientIdSuffix = ".apps.googleusercontent.com"

    /// Keeps the in-flight Apple request alive until its delegate fires.
    private var appleCoordinator: AppleSignInCoordinator?

    func isGoogleSignInAvailable() -> Bool {
        guard let clientId = Bundle.main.object(forInfoDictionaryKey: "GIDClientID") as? String else { return false }
        // An unset prefix leaves just the suffix (".apps.googleusercontent.com").
        return clientId.hasSuffix(Self.googleClientIdSuffix) && clientId.count > Self.googleClientIdSuffix.count
    }

    func isAppleSignInAvailable() -> Bool {
        let flag = Bundle.main.object(forInfoDictionaryKey: "MetoNativeAppleSignIn") as? String
        return flag?.uppercased() == "YES"
    }

    func signInWithGoogle(callback: IosNativeSignInCallback) {
        guard let presenter = PresentationContext.topViewController else {
            callback.onUnavailable(reason: "No view controller to present Google Sign-In")
            return
        }
        let rawNonce = Nonce.random()
        GIDSignIn.sharedInstance.signIn(
            withPresenting: presenter,
            hint: nil,
            additionalScopes: nil,
            nonce: Nonce.sha256(rawNonce)
        ) { result, error in
            if let error {
                if let signInError = error as? GIDSignInError, signInError.code == .canceled {
                    callback.onCancel()
                } else {
                    callback.onError(message: "Google Sign-In failed: \(error.localizedDescription)")
                }
                return
            }
            guard let user = result?.user, let idToken = user.idToken?.tokenString else {
                callback.onError(message: "Google did not return an ID token")
                return
            }
            callback.onSuccess(
                idToken: idToken,
                rawNonce: rawNonce,
                accessToken: user.accessToken.tokenString,
                displayName: user.profile?.name
            )
        }
    }

    func signInWithApple(callback: IosNativeSignInCallback) {
        let coordinator = AppleSignInCoordinator(callback: callback) { [weak self] in
            self?.appleCoordinator = nil
        }
        appleCoordinator = coordinator
        coordinator.start()
    }

    func signOutFromGoogle() {
        guard isGoogleSignInAvailable() else { return }
        GIDSignIn.sharedInstance.signOut()
    }
}
