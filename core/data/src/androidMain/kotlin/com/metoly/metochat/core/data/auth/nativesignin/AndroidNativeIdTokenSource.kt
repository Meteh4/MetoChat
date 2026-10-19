@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.auth.nativesignin

import android.content.Context
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import co.touchlab.kermit.Logger
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import com.metoly.metochat.core.common.suspendRunCatching
import com.metoly.metochat.core.model.auth.SocialProvider
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Android native sign-in:
 * - **Google**: Credential Manager + "Sign in with Google" ([GetSignInWithGoogleOption]), the
 *   current Google recommendation for an explicit sign-in button (replaces the deprecated
 *   `GoogleSignInClient` / One Tap APIs).
 * - **Apple**: Apple ships no Android SDK, so it is reported unavailable and the browser flow
 *   (Custom Tabs) is used, which is exactly Apple's documented approach for Android.
 *
 * Runtime problems that the browser flow can still solve (no Google Play services, no Google
 * account on the device, no foreground activity) map to [NativeIdTokenResult.Unavailable].
 */
internal class AndroidNativeIdTokenSource(
    private val appContext: Context,
    private val activityTracker: ForegroundActivityTracker,
    private val googleWebClientId: String,
) : NativeIdTokenSource {

    private val log = Logger.withTag("AndroidNativeIdTokenSource")
    private val credentialManager: CredentialManager by lazy { CredentialManager.create(appContext) }
    private val secureRandom = SecureRandom()

    override fun isAvailable(provider: SocialProvider): Boolean = when (provider) {
        SocialProvider.Google -> googleWebClientId.isNotBlank()
        SocialProvider.Apple -> false
    }

    override suspend fun requestIdToken(provider: SocialProvider): NativeIdTokenResult = when (provider) {
        SocialProvider.Google -> requestGoogleIdToken()
        SocialProvider.Apple -> NativeIdTokenResult.Unavailable
    }

    override suspend fun signOut() {
        suspendRunCatching { credentialManager.clearCredentialState(ClearCredentialStateRequest()) }
            .onFailure { log.w(it) { "Clearing the credential state failed" } }
    }

    private suspend fun requestGoogleIdToken(): NativeIdTokenResult {
        if (googleWebClientId.isBlank()) return NativeIdTokenResult.Unavailable
        // The bottom sheet must be attached to an activity of our task.
        val activity = activityTracker.currentActivity ?: return NativeIdTokenResult.Unavailable

        val rawNonce = generateRawNonce()
        val option = GetSignInWithGoogleOption.Builder(googleWebClientId)
            .setNonce(rawNonce.sha256Hex())
            .build()
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        return try {
            val credential = credentialManager.getCredential(activity, request).credential
            if (credential !is CustomCredential ||
                credential.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                return NativeIdTokenResult.Failure("Unexpected credential type: ${credential.type}")
            }
            val google = GoogleIdTokenCredential.createFrom(credential.data)
            NativeIdTokenResult.Success(
                idToken = google.idToken,
                rawNonce = rawNonce,
                displayName = google.displayName,
            )
        } catch (e: GetCredentialCancellationException) {
            log.d { "Google sign-in dismissed by the user: ${e.message}" }
            NativeIdTokenResult.Cancelled
        } catch (e: NoCredentialException) {
            log.i(e) { "No Google account available, falling back to the browser" }
            NativeIdTokenResult.Unavailable
        } catch (e: GetCredentialProviderConfigurationException) {
            log.i(e) { "Credential provider missing (no Google Play services?), falling back to the browser" }
            NativeIdTokenResult.Unavailable
        } catch (e: GetCredentialUnsupportedException) {
            log.i(e) { "Credential Manager unsupported on this device, falling back to the browser" }
            NativeIdTokenResult.Unavailable
        } catch (e: GetCredentialException) {
            NativeIdTokenResult.Failure("${e.type}: ${e.message}")
        } catch (e: GoogleIdTokenParsingException) {
            NativeIdTokenResult.Failure("Invalid Google ID token credential: ${e.message}")
        }
    }

    private fun generateRawNonce(): String {
        val bytes = ByteArray(NONCE_BYTES)
        secureRandom.nextBytes(bytes)
        return bytes.toHex()
    }

    private fun String.sha256Hex(): String =
        MessageDigest.getInstance("SHA-256").digest(encodeToByteArray()).toHex()

    private fun ByteArray.toHex(): String = joinToString(separator = "") { byte -> "%02x".format(byte) }

    private companion object {
        const val NONCE_BYTES = 32
    }
}
