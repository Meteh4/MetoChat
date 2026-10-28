@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.domain.message.usecase

import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.DeviceIdentity
import com.metoly.metochat.core.domain.message.repository.DeviceLinkRepository
import com.metoly.metochat.core.domain.message.repository.E2eeDeviceKeys
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Links a fresh installation by transferring the account identity inside an authenticated encrypted
 * envelope. The source phone keeps working; the target receives a fresh installation id and the same
 * P-256 account key pair so its stored history and future messages open on both devices.
 *
 * This deliberately shares a full-history key between linked devices (ADR 0052). It is not a
 * per-device fan-out protocol: a copied key cannot be remotely erased by revoking a login session.
 */
public class DeviceLinkUseCase(
    private val crypto: CryptoPlatform,
    private val repository: DeviceLinkRepository,
    private val deviceKeys: E2eeDeviceKeys,
) {

    /** Starts a target-side request and returns the opaque QR payload to display. */
    public suspend fun createRequest(): DeviceLinkQrCode {
        val identity = crypto.ensureIdentity()
        val token = crypto.generateDeviceLinkToken()
        val requestId = repository.createRequest(token, identity.publicKey)
        val payload = DeviceLinkPayload(requestId, token, identity.publicKey)
        return DeviceLinkQrCode(
            payload = LINK_PREFIX + Json.encodeToString(payload),
            requestId = requestId,
            token = token,
            targetPublicKey = identity.publicKey,
        )
    }

    /** The source device explicitly authorizes a QR request by encrypting its identity bundle to its target key. */
    public suspend fun authorize(code: String) {
        val payload = parse(code)
        val identityBundle = crypto.exportKeyBundle().encodeToByteArray()
        val envelope = crypto.encryptSession(payload.targetPublicKey, identityBundle)
        repository.completeRequest(payload.requestId, payload.token, envelope)
    }

    /** Polls a bounded pairing request and installs the account identity after the source approves. */
    public suspend fun awaitAndLink(code: DeviceLinkQrCode): DeviceIdentity? {
        val envelope = withTimeoutOrNull(REQUEST_TTL_MILLIS) {
            while (true) {
                repository.consumeRequest(code.requestId, code.token)?.let { return@withTimeoutOrNull it }
                delay(POLL_INTERVAL_MILLIS)
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } ?: return null

        // The QR target key is the only private key capable of opening this envelope. The identity
        // bundle is accepted only after its AEAD tag verifies, then immediately installed locally.
        val bundle = crypto.decryptSession(envelope).decodeToString()
        val linked = crypto.importKeyBundleAsLinkedDevice(bundle)
        deviceKeys.publishDeviceKey()
        return linked
    }

    private fun parse(code: String): DeviceLinkPayload {
        require(code.startsWith(LINK_PREFIX)) { "This QR code is not a MetoChat device-link request" }
        val payload = Json.decodeFromString<DeviceLinkPayload>(code.removePrefix(LINK_PREFIX))
        require(payload.version == LINK_VERSION) { "Unsupported device-link request version" }
        require(REQUEST_ID_PATTERN.matches(payload.requestId)) { "Invalid device-link request id" }
        require(TOKEN_PATTERN.matches(payload.token)) { "Invalid device-link token" }
        require(PUBLIC_KEY_PATTERN.matches(payload.targetPublicKey)) { "Invalid target public key" }
        return payload
    }

    private companion object {
        const val LINK_PREFIX = "metochat://device-link/"
        const val LINK_VERSION = 1
        const val REQUEST_TTL_MILLIS = 180_000L
        const val POLL_INTERVAL_MILLIS = 1_000L
        val REQUEST_ID_PATTERN = Regex(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
        )
        val TOKEN_PATTERN = Regex("[A-Za-z0-9_-]{43}")
        val PUBLIC_KEY_PATTERN = Regex("[A-Za-z0-9_-]{87}")
    }
}

/** Device-link code content is untrusted until parsed and authenticated by the server and AEAD. */
@Serializable
private data class DeviceLinkPayload(
    val requestId: String,
    val token: String,
    val targetPublicKey: String,
    val version: Int = 1,
)

/** Target-side data needed to render a QR and wait for its one-time response. */
@Serializable
public data class DeviceLinkQrCode(
    public val payload: String,
    public val requestId: String,
    public val token: String,
    public val targetPublicKey: String,
)
