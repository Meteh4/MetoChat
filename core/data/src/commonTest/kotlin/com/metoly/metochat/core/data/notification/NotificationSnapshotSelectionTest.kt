@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.crypto.TRUSTED_DEVICES_KEY_NAME
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.GROUP_SENDER_KEY_FORMAT_VERSION as FORMAT_VERSION
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The rule the iOS lock-screen preview is allowed to break the vault for, now that it lives in
 * `commonMain` (AUDIT-308).
 *
 * These cases were previously unreadable from a host: the same logic sat inline in
 * `IosNotificationSnapshotPublisher.kt`, in `iosMain`, and `core/data/src` has no `iosTest` source
 * set. That is exactly how AUDIT-306 shipped — a rule about which secrets may cross a process
 * boundary, with nothing executing it.
 */
class NotificationSnapshotSelectionTest {

    @Test
    fun onlyTheClassesTheExtensionMayHoldSurviveTheSelection() {
        val sender = "$GROUP_SENDER_KEY_ROW$GROUP:$SENDER:$KEY_ID"
        val entries = mapOf(
            IDENTITY_ROW to IDENTITY_VALUE,
            "crypto:$TRUSTED_DEVICES_KEY_NAME" to DEVICES_VALUE,
            "crypto:group-member-key:$GROUP:$SENDER" to PIN_VALUE,
            "${E2eeKeyManager.PEER_KEY_PREFIX}$CONV" to PEER_VALUE,
            "${E2eeKeyManager.PEER_ACCOUNT_PREFIX}$CONV" to ACCOUNT_VALUE,
            // Sealed under the same vault, listed in the same manifest, and none of the extension's business.
            sender to "$FORMAT_VERSION|$EPOCH|$KEY|$SIGNING|private",
            "vault:record-master-key" to RECORD_VALUE,
            // A sender-key material row from a format the app no longer writes: no match, no leak.
            "crypto:group-sender-key:other:$GROUP:$SENDER:$KEY_ID" to SENDER_OTHER_VALUE,
        )

        val selected = selectNotificationSnapshotSecrets(entries)

        assertEquals(
            mapOf(
                IDENTITY_ROW to IDENTITY_VALUE,
                "crypto:$TRUSTED_DEVICES_KEY_NAME" to DEVICES_VALUE,
                "crypto:group-member-key:$GROUP:$SENDER" to PIN_VALUE,
                "${E2eeKeyManager.PEER_KEY_PREFIX}$CONV" to PEER_VALUE,
                "${E2eeKeyManager.PEER_ACCOUNT_PREFIX}$CONV" to ACCOUNT_VALUE,
                sender to "$FORMAT_VERSION|$EPOCH|$KEY|$SIGNING|",
            ),
            selected,
        )
    }

    @Test
    fun thePrivateFieldIsBlankedInEveryEpochBlockNotOnlyTheFirst() {
        val sanitized = sanitizeGroupSession("$FORMAT_VERSION|1|2|3|4|5|6|7|8")

        assertEquals("$FORMAT_VERSION|1|2|3||5|6|7|", sanitized)
    }

    @Test
    fun materialTaggedWithADifferentFormatVersionIsRefusedEntirely() {
        assertTrue(GROUP_SENDER_KEY_ROW.contains(FORMAT_VERSION), "the row prefix must track the producer's version")
        assertNull(sanitizeGroupSession("other|1|2|3|4"))
        assertEquals(
            emptyMap<String, String>(),
            selectNotificationSnapshotSecrets(
                mapOf("crypto:group-sender-key:other:$GROUP:$SENDER:$KEY_ID" to "other|1|2|3|4"),
            ),
        )
    }

    @Test
    fun anEpochBlockThatIsNotFourFieldsWideIsRefused() {
        // A truncated value would otherwise be forwarded with the wrong field zeroed, which reads as
        // "the signing key is corrupt" inside the extension rather than "the app sent nothing".
        assertNull(sanitizeGroupSession("$FORMAT_VERSION|1|2|3"))
        assertEquals(
            emptyMap<String, String>(),
            selectNotificationSnapshotSecrets(
                mapOf("$GROUP_SENDER_KEY_ROW$GROUP:$SENDER:$KEY_ID" to "$FORMAT_VERSION|1|2|3"),
            ),
        )
    }

    private companion object {

        const val GROUP = "group-9"
        const val SENDER = "user-2"
        const val KEY_ID = "kid-3"
        const val CONV = "conv-1"
        const val EPOCH = "7"
        const val KEY = "base64-sender-key"
        const val SIGNING = "base64-signing-public"
        const val IDENTITY_VALUE = "identity-material"
        const val DEVICES_VALUE = "devices-material"
        const val PIN_VALUE = "pin-material"
        const val PEER_VALUE = "peer-material"
        const val ACCOUNT_VALUE = "peer-account-material"
        const val RECORD_VALUE = "record-master-material"
        const val SENDER_OTHER_VALUE = "other|1|2|3|4"
    }
}
