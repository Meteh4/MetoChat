@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.crypto.IDENTITY_KEY_NAME
import com.metoly.metochat.core.crypto.TRUSTED_DEVICES_KEY_NAME
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.MetadataCryptoKeyStore
import com.metoly.metochat.core.data.e2ee.PersistentGroupKeySessionStore

/**
 * Which of the locally held secrets the iOS notification extension is allowed to receive, and in what
 * form. This is the boundary that keeps a locked-screen preview decryptable without turning the
 * extension into a second copy of the vault, so it lives here rather than inline in the publisher:
 * `core/data` has no `iosTest` source set, and a rule written in `iosMain` is a rule no host tests
 * (AUDIT-306, AUDIT-308).
 *
 * The names are assembled from the constants the **writers** use instead of being spelled out again.
 * Three copies of `"crypto:group-sender-key:v1:…"` — the metadata key here, the value's own version
 * field below, and the string the Swift extension builds at
 * `iosApp/NotificationServiceExtension/NotificationPreviewCrypto.swift:180` — is how a format bump
 * turns into a silent "no previews" rather than an error. Binding the Kotlin side to
 * [PersistentGroupKeySessionStore.FORMAT_VERSION] removes two of the three; the Swift copy is the
 * residual risk and is recorded as its own candidate box.
 */
internal fun selectNotificationSnapshotSecrets(entries: Map<String, String>): Map<String, String> =
    entries.mapNotNull { (name, value) ->
        when {
            name == IDENTITY_ROW || name == TRUSTED_DEVICES_ROW || name.startsWith(GROUP_MEMBER_KEY_ROW) ||
                name.startsWith(E2eeKeyManager.PEER_KEY_PREFIX) || name.startsWith(E2eeKeyManager.PEER_ACCOUNT_PREFIX) ->
                name to value

            name.startsWith(GROUP_SENDER_KEY_ROW) -> sanitizeGroupSession(value)?.let { name to it }
            else -> null
        }
    }.toMap()

/** The extension verifies with the signing PUBLIC key; it must never receive the private one. */
internal fun sanitizeGroupSession(value: String): String? {
    val fields = value.split('|').toMutableList()
    if (fields.firstOrNull() != PersistentGroupKeySessionStore.FORMAT_VERSION ||
        (fields.size - 1) % FIELDS_PER_EPOCH != 0
    ) {
        return null
    }
    // The private field is the last of every four-field epoch block, counted from the version tag, so the
    // walk starts at index 4 — the same `FIELDS_PER_EPOCH` the producer's own parser uses.
    for (index in FIELDS_PER_EPOCH until fields.size step FIELDS_PER_EPOCH) fields[index] = ""
    return fields.joinToString("|")
}

private const val FIELDS_PER_EPOCH = 4

internal val IDENTITY_ROW: String = MetadataCryptoKeyStore.PREFIX + IDENTITY_KEY_NAME

private val TRUSTED_DEVICES_ROW: String = MetadataCryptoKeyStore.PREFIX + TRUSTED_DEVICES_KEY_NAME

private val GROUP_MEMBER_KEY_ROW: String = MetadataCryptoKeyStore.PREFIX + "group-member-key:"

internal val GROUP_SENDER_KEY_ROW: String =
    MetadataCryptoKeyStore.PREFIX + "group-sender-key:" + PersistentGroupKeySessionStore.FORMAT_VERSION + ":"
