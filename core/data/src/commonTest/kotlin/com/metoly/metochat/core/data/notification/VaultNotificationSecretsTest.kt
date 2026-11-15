@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.IDENTITY_KEY_NAME
import com.metoly.metochat.core.crypto.TRUSTED_DEVICES_KEY_NAME
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.data.e2ee.RECORD_MASTER_KEY_NAME
import com.metoly.metochat.core.data.e2ee.recordVaultName
import com.metoly.metochat.core.data.fake.FakeMetadataDao
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * The iOS snapshot's key inventory, read through the vault (AUDIT-306).
 *
 * These cases exist because the sealing moved four secret classes out of the plaintext metadata table
 * and the notification path kept reading that table: no test could notice, because `core:data` has no
 * `iosTest` source set and the publisher lives in `iosMain`. Moving the assembly here is what makes it
 * checkable on a host.
 */
class VaultNotificationSecretsTest {

    private val metadata = FakeMetadataDao()
    private val store = InMemoryCryptoKeyStore()
    private val secrets = VaultNotificationSecrets(metadata = metadata, keyStore = store)

    @Test
    fun sealedNamesAreSourcedFromTheVaultWhenNoLegacyRowExists() = runTest {
        store.write(IDENTITY_KEY_NAME, IDENTITY_VALUE)
        store.write(TRUSTED_DEVICES_KEY_NAME, DEVICES_VALUE)

        assertEquals(
            mapOf(
                "crypto:$IDENTITY_KEY_NAME" to IDENTITY_VALUE,
                "crypto:$TRUSTED_DEVICES_KEY_NAME" to DEVICES_VALUE,
            ),
            secrets.observe(OWNER).first(),
        )
    }

    @Test
    fun groupSecretsAppearOnlyOnceTheOwnerManifestListsThem() = runTest {
        val sender = "group-sender-key:v1:$GROUP:$SENDER:$KEY_ID"
        store.write(sender, SENDER_VALUE)
        store.write(IDENTITY_KEY_NAME, IDENTITY_VALUE)

        assertEquals(
            mapOf("crypto:$IDENTITY_KEY_NAME" to IDENTITY_VALUE),
            secrets.observe(OWNER).first(),
        )

        recordVaultName(metadata, OWNER, sender)

        assertEquals(
            mapOf(
                "crypto:$IDENTITY_KEY_NAME" to IDENTITY_VALUE,
                "crypto:$sender" to SENDER_VALUE,
            ),
            secrets.observe(OWNER).first(),
        )
    }

    @Test
    fun aNameOutsideTheAllowedClassesIsNeverAskedForNotMerelyOmitted() = runTest {
        val asked = mutableListOf<String>()
        val guarded = VaultNotificationSecrets(
            metadata = metadata,
            keyStore = object : CryptoKeyStore {

                override suspend fun read(name: String): String? {
                    asked += name
                    return null
                }

                override suspend fun write(name: String, value: String) = Unit

                override suspend fun delete(name: String) = Unit
            },
        )
        // The record master key is sealed under the same vault and is in this account's manifest. It
        // has nothing to do with decrypting a pushed notification, so it must not even be read.
        recordVaultName(metadata, OWNER, RECORD_MASTER_KEY_NAME)

        assertEquals(emptyMap(), guarded.observe(OWNER).first())
        assertTrue(asked.contains(IDENTITY_KEY_NAME), "the identity key should have been read")
        assertFalse(asked.contains(RECORD_MASTER_KEY_NAME), "the record master key must never be read")
    }

    @Test
    fun aNameThatReadsBackAsNothingIsOmittedRatherThanEmittedEmpty() = runTest {
        // The devices key is in the fixed set but has never been written on this device: handing the
        // extension an empty value would look like a key, and a locked vault would look like a corrupt one.
        recordVaultName(metadata, OWNER, TRUSTED_DEVICES_KEY_NAME)
        store.write(IDENTITY_KEY_NAME, IDENTITY_VALUE)

        val emitted = secrets.observe(OWNER).first()

        assertEquals(mapOf("crypto:$IDENTITY_KEY_NAME" to IDENTITY_VALUE), emitted)
        assertFalse(emitted.containsKey("crypto:$TRUSTED_DEVICES_KEY_NAME"))
    }

    private companion object {

        const val OWNER = "owner-1"
        const val GROUP = "group-9"
        const val SENDER = "user-2"
        const val KEY_ID = "kid-3"
        const val IDENTITY_VALUE = "identity-material"
        const val DEVICES_VALUE = "devices-material"
        const val SENDER_VALUE = "sender-material"
    }
}
