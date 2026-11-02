@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.feature.chat.impl.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MlsDeviceQrPayloadTest {
    private val alice = "11111111-1111-1111-1111-111111111111"
    private val code = "01234 12345 23456 34567 45678 56789 60000 65535"
    private val device = "my-phone-01"

    @Test
    fun signedInstallationsOwnCodeRoundTripsWithExactAccountAndDevice() {
        val payload = MlsDeviceQrPayload.fromOwnCode(alice, device, code)!!
        assertEquals(alice, payload.userId)
        assertEquals(device, payload.deviceId)
        assertEquals(code.replace(" ", ""), payload.digits)
        assertEquals(payload, MlsDeviceQrPayload.parse(payload.encode()))
    }

    @Test
    fun anotherProtocolOrMalformedQrIsNeverADeviceComparison() {
        val valid = MlsDeviceQrPayload.fromOwnCode(alice, device, code)!!.encode()
        for (invalid in listOf(
            code.replace(" ", ""), // Legacy-style code cannot approve an MLS installation.
            "https://example.invalid/$valid", "$valid/trailing", "$valid ",
            valid.replace("metochat-mls-device-v1", "metochat-mls-device-v2"),
            valid.replace(device, "$device:another"),
            valid.dropLast(1), valid + "0", "x".repeat(261),
        )) assertNull(MlsDeviceQrPayload.parse(invalid), invalid)
    }

    @Test
    fun onlyAnExactEightGroupNativeCodeAndSafeIdentityFieldsCanBeShown() {
        assertNull(MlsDeviceQrPayload.fromOwnCode(alice, device, "12345 67890"))
        assertNull(MlsDeviceQrPayload.fromOwnCode(alice, device, code.replace('0', 'A')))
        assertNull(MlsDeviceQrPayload.fromOwnCode("bad:account", device, code))
        assertNull(MlsDeviceQrPayload.fromOwnCode(alice, "bad:device", code))
        assertNull(MlsDeviceQrPayload.parse("metochat-mls-device-v1:$alice:$device:" + "A".repeat(40)))
    }
}
