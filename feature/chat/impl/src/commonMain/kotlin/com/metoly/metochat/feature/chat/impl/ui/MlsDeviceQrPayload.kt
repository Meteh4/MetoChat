@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

/** A device code QR is NOT a trust assertion. Its account and installation IDs prevent a scan of
 * another row (or a legacy safety number) from being accidentally submitted for this one; only
 * the owner-bound native signer/tree check may record the comparison. Never send this payload in
 * a chat as purported independent evidence. */
internal data class MlsDeviceQrPayload(val userId: String, val deviceId: String, val digits: String) {
    fun encode(): String = "$TAG:$userId:$deviceId:$digits"

    companion object {
        private const val TAG = "metochat-mls-device-v1"
        private const val MAX_LENGTH = 260
        private val userIdPattern = Regex("[A-Za-z0-9_-]{1,64}")
        private val deviceIdPattern = Regex("[A-Za-z0-9_-]{8,128}")
        private val digitPattern = Regex("[0-9]{40}")

        /** Only the current installation's native eight-group code should be displayed. */
        fun fromOwnCode(userId: String, deviceId: String, code: String): MlsDeviceQrPayload? {
            val groups = code.split(' ')
            if (!userIdPattern.matches(userId) || !deviceIdPattern.matches(deviceId) ||
                groups.size != 8 || groups.any { it.length != 5 || it.any { c -> c !in '0'..'9' } }
            ) return null
            return MlsDeviceQrPayload(userId, deviceId, groups.joinToString(""))
        }

        /** The scanner's raw text is untrusted. No URL, prefix-only match, legacy QR, delimiter
         * injection or partial code is silently accepted as a device comparison. */
        fun parse(raw: String): MlsDeviceQrPayload? {
            if (raw.length !in 1..MAX_LENGTH) return null
            val fields = raw.split(':')
            if (fields.size != 4 || fields[0] != TAG ||
                !userIdPattern.matches(fields[1]) || !deviceIdPattern.matches(fields[2]) ||
                !digitPattern.matches(fields[3])
            ) return null
            return MlsDeviceQrPayload(fields[1], fields[2], fields[3])
        }
    }
}
