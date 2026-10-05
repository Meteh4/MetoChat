package com.metoly.metochat.nativesignin

/**
 * Native sign-in UI implemented in Swift (`iosApp/iosApp/NativeSignIn/NativeSignInBridge.swift`),
 * because AuthenticationServices delegates and the GoogleSignIn SDK are Swift/ObjC-first APIs.
 *
 * Contract for implementations:
 * - Every `signInWith…` call MUST finish by invoking exactly one [IosNativeSignInCallback] method,
 *   on the main thread.
 * - Generate a new cryptographically random nonce per request, give its SHA-256 (hex) to the
 *   provider and report the raw value through [IosNativeSignInCallback.onSuccess].
 */
public interface IosNativeSignInBridge {

    /** `true` when the GoogleSignIn SDK is configured (`GIDClientID` in Info.plist). */
    public fun isGoogleSignInAvailable(): Boolean

    /** `true` when the "Sign in with Apple" capability is enabled for this build. */
    public fun isAppleSignInAvailable(): Boolean

    public fun signInWithGoogle(callback: IosNativeSignInCallback)

    public fun signInWithApple(callback: IosNativeSignInCallback)

    /** Forgets the cached Google account (local only). */
    public fun signOutFromGoogle()
}
