@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.device

/**
 * What a device signs to say "this key belongs to this account, on this device, at this version" (P02-004, ADR 0065 §3).
 *
 * The payload lands inside the MLS `BasicCredential` identity bytes, and a `BasicCredential` is **not** self-authenticating (ADR 0064): whoever reads it must be able to
 * recompute these exact bytes and check a signature over them, or the credential is only a string somebody typed. That is why the encoding is specified here rather than
 * left to whatever the serialiser of the day does — two encoders that disagree produce two bytes strings, and a signature over either would then be "valid" for a
 * credential the other side cannot read.
 *
 * The ciphersuite is part of the payload because ADR 0064 fixed it per protocol version: a credential bound under one ciphersuite must not be read as a credential under
 * another, or a downgrade would be a re-interpretation of the same signature instead of a refusal.
 */
internal data class DeviceBindingPayload(
    val accountId: String,
    val deviceId: String,
    /** Which generation of the device's key this is; a rotated leaf key is a new version, not a new device. */
    val keyVersion: Int,
    /** The MLS ciphersuite the key belongs to, from [DeviceBindingFormat.SUPPORTED_CIPHERSUITES]. */
    val ciphersuite: String,
    /** A stable fingerprint of the leaf signature public key, so a proof cannot be paired with another key. */
    val signingKeyFingerprint: String,
)

/** A payload that could not be read back, with the reason named rather than folded into `null`. */
internal sealed interface DeviceBindingFailure {
    data object UnknownFormatVersion : DeviceBindingFailure
    data object UnsupportedCiphersuite : DeviceBindingFailure
    data class Malformed(val detail: String) : DeviceBindingFailure
}

/**
 * The one encoder and decoder for [DeviceBindingPayload].
 *
 * Layout, byte for byte: a domain tag (so these bytes can never be confused with any other signed message in this app), a format version, then five fields in fixed order,
 * each as a 4-byte big-endian length followed by its UTF-8 bytes (or the 4-byte integer, for [DeviceBindingPayload.keyVersion]).
 *
 * The length prefixes are not decoration: plain concatenation makes `("ab", "c")` and `("a", "bc")` the same bytes, and two different device bindings would then carry the
 * same signature. The field order is fixed here rather than taken from a map, because a map's iteration order is an implementation detail and a signature must never depend
 * on one.
 */
internal object DeviceBindingFormat {

    /** ADR 0064's selection. A credential naming anything else is refused rather than guessed at. */
    val SUPPORTED_CIPHERSUITES: Set<String> = setOf("MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519")

    const val FORMAT_VERSION: Int = 1

    private val DOMAIN_TAG: ByteArray = "metochat.device-binding".encodeToByteArray()
    private const val FIELD_COUNT: Int = 5

    fun encode(payload: DeviceBindingPayload): ByteArray {
        val out = mutableListOf<Byte>()
        out += DOMAIN_TAG.toList()
        out += FORMAT_VERSION.stbe()
        listOf(payload.accountId, payload.deviceId).forEach { field -> out += field.utf8Field() }
        out += payload.keyVersion.stbe()
        out += payload.ciphersuite.utf8Field()
        out += payload.signingKeyFingerprint.utf8Field()
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): Result<DeviceBindingPayload> {
        val reader = Reader(bytes)
        val tag = reader.take(DOMAIN_TAG.size) ?: return failure(DeviceBindingFailure.Malformed("truncated tag"))
        if (!tag.contentEquals(DOMAIN_TAG)) return failure(DeviceBindingFailure.Malformed("not a device binding"))
        val version = reader.int() ?: return failure(DeviceBindingFailure.Malformed("truncated version"))
        if (version != FORMAT_VERSION) return failure(DeviceBindingFailure.UnknownFormatVersion)
        val accountId = reader.text() ?: return failure(DeviceBindingFailure.Malformed("truncated account id"))
        val deviceId = reader.text() ?: return failure(DeviceBindingFailure.Malformed("truncated device id"))
        val keyVersion = reader.int() ?: return failure(DeviceBindingFailure.Malformed("truncated key version"))
        val ciphersuite = reader.text() ?: return failure(DeviceBindingFailure.Malformed("truncated ciphersuite"))
        val fingerprint = reader.text() ?: return failure(DeviceBindingFailure.Malformed("truncated fingerprint"))
        if (!reader.exhausted()) return failure(DeviceBindingFailure.Malformed("trailing bytes"))
        if (ciphersuite !in SUPPORTED_CIPHERSUITES) return failure(DeviceBindingFailure.UnsupportedCiphersuite)
        return Result.success(
            DeviceBindingPayload(
                accountId = accountId,
                deviceId = deviceId,
                keyVersion = keyVersion,
                ciphersuite = ciphersuite,
                signingKeyFingerprint = fingerprint,
            ),
        )
    }

    /** The bytes a device's leaf signature key signs, and the bytes a verifier recomputes. */
    fun signedBytes(payload: DeviceBindingPayload): ByteArray = encode(payload)

    private fun failure(cause: DeviceBindingFailure): Result<DeviceBindingPayload> =
        Result.failure(DeviceBindingException(cause))

    private fun List<Byte>.toByteArray(): ByteArray = ByteArray(size) { index -> this[index] }

    private fun Int.stbe(): List<Byte> = listOf(
        (this shr 24).toByte(),
        (this shr 16).toByte(),
        (this shr 8).toByte(),
        toByte(),
    )

    private fun String.utf8Field(): List<Byte> {
        val body = encodeToByteArray()
        return body.size.stbe() + body.toList()
    }

    private class Reader(private val bytes: ByteArray) {
        private var offset: Int = 0

        fun exhausted(): Boolean = offset == bytes.size

        fun take(count: Int): ByteArray? {
            if (count < 0 || offset + count > bytes.size) return null
            val slice = bytes.copyOfRange(offset, offset + count)
            offset += count
            return slice
        }

        fun int(): Int? {
            val raw = take(4) ?: return null
            return ((raw[0].toInt() and 0xFF) shl 24) or
                ((raw[1].toInt() and 0xFF) shl 16) or
                ((raw[2].toInt() and 0xFF) shl 8) or
                (raw[3].toInt() and 0xFF)
        }

        fun text(): String? {
            val length = int() ?: return null
            if (length < 0 || length > bytes.size - offset) return null
            val raw = take(length) ?: return null
            return raw.decodeToString(throwOnInvalidSequence = true)
        }
    }
}

/** Carries a [DeviceBindingFailure] through a [Result], because the reason has to survive to the caller. */
internal class DeviceBindingException(val failure: DeviceBindingFailure) : Exception(failure.toString())
