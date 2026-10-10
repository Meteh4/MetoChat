import AuthenticationServices
import Shared

/// Runs one native "Sign in with Apple" request (AuthenticationServices) and reports the result
/// to Kotlin. Retained by `NativeSignInBridge` until it finishes.
final class AppleSignInCoordinator: NSObject {

    private let callback: IosNativeSignInCallback
    private let rawNonce = Nonce.random()
    private let onFinish: () -> Void

    init(callback: IosNativeSignInCallback, onFinish: @escaping () -> Void) {
        self.callback = callback
        self.onFinish = onFinish
    }

    func start() {
        let request = ASAuthorizationAppleIDProvider().createRequest()
        request.requestedScopes = [.fullName, .email]
        request.nonce = Nonce.sha256(rawNonce)

        let controller = ASAuthorizationController(authorizationRequests: [request])
        controller.delegate = self
        controller.presentationContextProvider = self
        controller.performRequests()
    }

    private static func displayName(from components: PersonNameComponents?) -> String? {
        guard let components else { return nil }
        let name = PersonNameComponentsFormatter.localizedString(from: components, style: .default)
        return name.isEmpty ? nil : name
    }
}

extension AppleSignInCoordinator: ASAuthorizationControllerDelegate {

    func authorizationController(
        controller: ASAuthorizationController,
        didCompleteWithAuthorization authorization: ASAuthorization
    ) {
        defer { onFinish() }
        guard
            let credential = authorization.credential as? ASAuthorizationAppleIDCredential,
            let tokenData = credential.identityToken,
            let idToken = String(data: tokenData, encoding: .utf8)
        else {
            callback.onError(message: "Apple did not return an identity token")
            return
        }
        callback.onSuccess(
            idToken: idToken,
            rawNonce: rawNonce,
            accessToken: nil,
            displayName: Self.displayName(from: credential.fullName)
        )
    }

    func authorizationController(controller: ASAuthorizationController, didCompleteWithError error: Error) {
        defer { onFinish() }
        if let authError = error as? ASAuthorizationError, authError.code == .canceled {
            callback.onCancel()
        } else {
            callback.onError(message: "Sign in with Apple failed: \(error.localizedDescription)")
        }
    }
}

extension AppleSignInCoordinator: ASAuthorizationControllerPresentationContextProviding {

    func presentationAnchor(for controller: ASAuthorizationController) -> ASPresentationAnchor {
        PresentationContext.keyWindow ?? ASPresentationAnchor()
    }
}
