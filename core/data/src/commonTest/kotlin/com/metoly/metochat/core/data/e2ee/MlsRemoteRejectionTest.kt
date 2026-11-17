@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * The reading a caller gets out of a database refusal (P03-011), pinned for the registration ceiling (P02-036).
 *
 * WHY THESE THREE. The enum's whole design claim is that a code means nothing on its own — the migration history
 * reuses SQLSTATEs across functions, which is why [MlsRemoteRejection] is keyed by RPC. So the useful tests are
 * not "does the entry exist" but "does it exist *for the right function*, and does it refuse to answer for
 * another one" — and, for the two ceilings on the registration path, that they refuse to answer for *each
 * other*. The third case is the one a future edit can break silently: the token string is the contract the
 * coordinator logs and the diagnostics key on, and the SQL message it mirrors is
 * `device_registration_quota_exceeded` in `20270118131200_mls_device_registration_quota.sql`.
 */
class MlsRemoteRejectionTest {

    @Test
    fun registrationQuotaIsTypedAndNotRetryable() {
        val refusal = MlsRemoteRejection.classify(rpc = "register_mls_device", sqlState = "EE032")
        assertEquals(MlsRemoteRejection.RegisterQuotaExceeded, refusal)
        assertEquals(MlsFailureCode.DeviceRegistrationQuotaExceeded, refusal.code)
        assertFalse(refusal.retryable, "a window-based ceiling is not outlasted by an immediate retry")
    }

    @Test
    fun theSameCodeIsNotReadAsAQuotaInAnotherRpc() {
        // EE032 means the registration window elsewhere only. Any other function raising it is unclassified, so a
        // caller cannot inherit this advice by accident.
        assertEquals(
            MlsRemoteRejection.Unclassified,
            MlsRemoteRejection.classify(rpc = "publish_mls_key_package", sqlState = "EE032"),
        )
    }

    @Test
    fun keyUpdateQuotaIsTypedAndNotRetryable() {
        val refusal = MlsRemoteRejection.classify(rpc = "register_mls_device", sqlState = "EE033")
        assertEquals(MlsRemoteRejection.RegisterKeyUpdateQuotaExceeded, refusal)
        assertEquals(MlsFailureCode.KeyUpdateQuotaExceeded, refusal.code)
        assertFalse(refusal.retryable, "an update window is not outlasted by an immediate retry either")
    }

    @Test
    fun theTwoRegistrationCeilingsKeepSeparateMeanings() {
        // Same function, same shape of refusal, different owner action. They share an RPC, which is exactly why
        // the classifier needs the code as well: collapsing them would tell a person with too many devices to
        // rotate a key, and tell a churning device to buy hardware.
        val byRpc = "register_mls_device"
        assertNotEquals(
            MlsRemoteRejection.classify(rpc = byRpc, sqlState = "EE032").code,
            MlsRemoteRejection.classify(rpc = byRpc, sqlState = "EE033").code,
        )
        assertEquals(
            "key_update_quota_exceeded",
            MlsRemoteRejection.classify(rpc = byRpc, sqlState = "EE033").code.value,
        )
    }

    @Test
    fun quotaTokenMirrorsTheSqlMessageAndAnUnknownCodeStaysLocal() {
        assertEquals("device_registration_quota_exceeded", MlsRemoteRejection.RegisterQuotaExceeded.code.value)
        assertEquals("register_mls_device", MlsRemoteRejection.RegisterQuotaExceeded.rpc)
        // P03-034: a refusal's server text never becomes a diagnostic. The fallback for anything unmapped is the
        // one local token, so a new EE code on this RPC cannot smuggle prose into a log line or a retry decision.
        assertEquals(MlsFailureCode.RemoteRefused, MlsRemoteRejection.Unclassified.code)
        assertTrue(MlsRemoteRejection.Unclassified.rpc.isEmpty())
    }
}
