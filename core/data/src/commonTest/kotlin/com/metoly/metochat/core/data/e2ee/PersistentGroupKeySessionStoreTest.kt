@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.GroupMessageSignature
import com.metoly.metochat.core.domain.group.GroupSenderKeyMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class PersistentGroupKeySessionStoreTest {

    private val keys = InMemoryCryptoKeyStore()
    private val store = PersistentGroupKeySessionStore(keys)
    private val signing = GroupMessageSignature().generateKeyPair()

    private fun material(seed: Byte, privateKey: String? = null) = GroupSenderKeyMaterial(
        encryptionKey = ByteArray(32) { seed },
        signingPublicKey = signing.publicKey,
        signingPrivateKey = privateKey,
    )

    @Test
    fun keysAreSeparatedByGroupSenderEpochAndIdentity() = runTest {
        store.write("group", 3, "alice", "identity-a", material(1))
        store.write("group", 4, "alice", "identity-a", material(2))
        store.write("group", 3, "bob", "identity-a", material(3))
        store.write("other", 3, "alice", "identity-a", material(4))
        store.write("group", 3, "alice", "identity-b", material(5))

        assertContentEquals(ByteArray(32) { 1 }, assertNotNull(store.read("group", 3, "alice", "identity-a")).encryptionKey)
        assertContentEquals(ByteArray(32) { 2 }, assertNotNull(store.read("group", 4, "alice", "identity-a")).encryptionKey)
        assertContentEquals(ByteArray(32) { 3 }, assertNotNull(store.read("group", 3, "bob", "identity-a")).encryptionKey)
        assertContentEquals(ByteArray(32) { 4 }, assertNotNull(store.read("other", 3, "alice", "identity-a")).encryptionKey)
        assertContentEquals(ByteArray(32) { 5 }, assertNotNull(store.read("group", 3, "alice", "identity-b")).encryptionKey)
        assertNull(store.read("group", 3, "alice", "identity-c"))
        assertNull(store.read("group", 5, "alice", "identity-a"))
    }

    @Test
    fun theSameEpochIsReplacedNotMerged() = runTest {
        store.write("group", 2, "alice", "identity-a", material(1))
        store.write("group", 2, "alice", "identity-a", material(9))
        assertContentEquals(ByteArray(32) { 9 }, assertNotNull(store.read("group", 2, "alice", "identity-a")).encryptionKey)
    }

    @Test
    fun onlyABoundedNumberOfEpochsIsKept() = runTest {
        (1L..20L).forEach { store.write("group", it, "alice", "identity-a", material(it.toByte())) }
        assertNull(store.read("group", 1, "alice", "identity-a"))
        assertNull(store.read("group", 4, "alice", "identity-a"))
        (5L..20L).forEach { epoch ->
            assertContentEquals(
                ByteArray(32) { epoch.toByte() },
                assertNotNull(store.read("group", epoch, "alice", "identity-a")).encryptionKey,
            )
        }
    }

    @Test
    fun aSelfEnvelopeSigningKeySurvivesButMalformedInputDoesNot() = runTest {
        store.write("group", 1, "alice", "identity-a", material(1, privateKey = signing.privateKey))
        assertEquals(signing.privateKey, assertNotNull(store.read("group", 1, "alice", "identity-a")).signingPrivateKey)
        store.write("group", 1, "alice", "identity-a", GroupSenderKeyMaterial(ByteArray(31), signing.publicKey))
        store.write("group", 1, "alice", "identity-a", GroupSenderKeyMaterial(ByteArray(32), ""))
        store.write("group/../../etc", 1, "alice", "identity-a", material(6))
        store.write("group", 0, "alice", "identity-a", material(6))
        store.write("group", 1, "", "identity-a", material(6))
        assertNull(store.read("group/../../etc", 1, "alice", "identity-a"))
        assertNull(store.read("group", 0, "alice", "identity-a"))
        assertNull(store.read("group", 1, "", "identity-a"))
        // Invalid writes are ignored, not allowed to erase a previously authenticated key.
        assertEquals(signing.privateKey, assertNotNull(store.read("group", 1, "alice", "identity-a")).signingPrivateKey)
    }

    @Test
    fun aCorruptedOrTruncatedEntryReadsAsMissing() = runTest {
        keys.write("group-sender-key:v1:group:alice:identity-a", "not-a-record")
        assertNull(store.read("group", 1, "alice", "identity-a"))
        keys.write(
            "group-sender-key:v1:group:alice:identity-a",
            "v1|1|AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8|${signing.publicKey}",
        )
        assertNull(store.read("group", 1, "alice", "identity-a"))
        keys.write(
            "group-sender-key:v1:group:alice:identity-a",
            "v1|1|AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8|${signing.publicKey}|",
        )
        assertNotNull(store.read("group", 1, "alice", "identity-a"))
    }
}
