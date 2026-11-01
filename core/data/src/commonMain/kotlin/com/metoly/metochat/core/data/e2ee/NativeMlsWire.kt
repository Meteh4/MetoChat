package com.metoly.metochat.core.data.e2ee

import kotlin.time.Instant
import kotlin.uuid.Uuid

/** The v1 binary ABI is identical on Android JNI and iOS C interop. No MLS parsing in the host. */
internal fun nativeMlsUuidBytes(value: String): ByteArray {
    require(Uuid.parse(value).toString() == value) { "Invalid MLS account ID" }
    val hex = value.replace("-", "")
    return ByteArray(16) { index -> hex.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
}

internal fun nativeMlsRoster(devices: List<MlsPinnedDevice>): ByteArray {
    require(devices.size in 1..256 && devices.map { it.deviceId }.distinct().size == devices.size &&
        devices.all { it.deviceId.length in 8..128 && it.deviceId.all(::validMlsAscii) &&
            it.signatureKey.size == 32 }) { "Invalid MLS device roster" }
    val wire = ByteArray(2 + devices.sumOf { 1 + it.deviceId.length + 32 })
    wire[0] = (devices.size ushr 8).toByte()
    wire[1] = devices.size.toByte()
    var at = 2
    devices.forEach { member ->
        wire[at++] = member.deviceId.length.toByte()
        val id = member.deviceId.encodeToByteArray()
        id.copyInto(wire, at)
        at += id.size
        member.signatureKey.copyInto(wire, at)
        at += 32
    }
    return wire
}

private fun validMlsAscii(char: Char) = char in 'a'..'z' || char in 'A'..'Z' ||
    char in '0'..'9' || char == '_' || char == '-'

/** Reject truncated, overlong and trailing responses before allocating a package wire. */
internal fun nativeMlsPackages(bytes: ByteArray): List<MlsLocallyPreparedPackage> {
    if (bytes.isEmpty()) return emptyList()
    var at = 0
    fun take(size: Int): ByteArray {
        require(size >= 0 && size <= bytes.size - at) { "Truncated MLS package buffer" }
        return bytes.copyOfRange(at, at + size).also { at += size }
    }
    fun u32(): Int {
        val raw = take(4)
        return ((raw[0].toInt() and 255) shl 24) or ((raw[1].toInt() and 255) shl 16) or
            ((raw[2].toInt() and 255) shl 8) or (raw[3].toInt() and 255)
    }
    fun i64(): Long {
        val raw = take(8)
        var value = 0L
        raw.forEach { value = (value shl 8) or (it.toLong() and 255L) }
        return value
    }
    val count = u32()
    require(count in 1..100) { "Invalid MLS package count" }
    val packages = ArrayList<MlsLocallyPreparedPackage>(count)
    repeat(count) {
        val reference = take(32)
        val expires = i64()
        val size = u32()
        require(size in 32..32768) { "Invalid MLS package wire" }
        packages += MlsLocallyPreparedPackage(reference, take(size), Instant.fromEpochSeconds(expires))
    }
    require(at == bytes.size) { "Trailing MLS package bytes" }
    return packages
}
