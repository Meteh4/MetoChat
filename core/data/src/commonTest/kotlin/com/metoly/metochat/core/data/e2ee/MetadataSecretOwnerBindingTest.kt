@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/**
 * P01-013's acceptance, taken literally: a secret held in the `metadata` table decrypts only under the account that wrote it.
 *
 * The chain is the production one — [OwnerBoundVault] inside [VaultCryptoKeyStore] — with a fake provider underneath. The account is a variable, because an account
 * switch does not rebuild the vault: it changes the namespace every name resolves in.
 */
class MetadataSecretOwnerBindingTest {

    private val inner = InMemorySecretVault()
    private var namespace: VaultNamespace? = VaultNamespace(OWNER_A, INSTALLATION)
    private val plain = InMemoryCryptoKeyStore()
    private val store = VaultCryptoKeyStore(
        vault = OwnerBoundVault(inner) { namespace },
        sealedNames = setOf(IDENTITY),
        plain = plain,
        journal = Journal(),
    )

    @Test
    fun anotherAccountsIdentityIsNotTheOneThatOpensAndItsWriteStaysInItsOwnNamespace() = runTest {
        store.writeState(IDENTITY, VALUE)
        val sealedForA = assertNotNull(inner.stored("vault/$OWNER_A/$INSTALLATION/$IDENTITY"))
        namespace = VaultNamespace(OWNER_B, INSTALLATION)

        // For B the row is **absent**, not corrupt: B has no identity yet, and creating one is what a new account should do.
        // The security property is that it is B's own — never A's.
        assertEquals(KeyStoreRead.Absent, store.readState(IDENTITY))
        assertNull(plain.read(IDENTITY), "nothing falls back to the plaintext store")
        store.writeState(IDENTITY, OTHER_VALUE)

        assertEquals(
            sealedForA.toList(),
            inner.stored("vault/$OWNER_A/$INSTALLATION/$IDENTITY")?.toList(),
            "A's sealed identity is untouched by B's write",
        )
        namespace = VaultNamespace(OWNER_A, INSTALLATION)
        assertEquals(VALUE, assertIs<KeyStoreRead.Value>(store.readState(IDENTITY)).value)
    }

    @Test
    fun aSignedOutDeviceDoesNotReportItsIdentityAsAbsent() = runTest {
        store.writeState(IDENTITY, VALUE)
        namespace = null

        val state = store.readState(IDENTITY)

        // Absent would invite a caller to create an identity for nobody, which is the regeneration ADR 0066 §4 forbids.
        assertIs<KeyStoreRead.Unreadable>(state)
    }

    @Test
    fun switchingBackOpensTheSameSecretAndKeepsTheOtherAccountsApart() = runTest {
        store.writeState(IDENTITY, VALUE)
        namespace = VaultNamespace(OWNER_B, INSTALLATION)
        store.writeState(IDENTITY, OTHER_VALUE)
        namespace = VaultNamespace(OWNER_A, INSTALLATION)

        assertEquals(VALUE, assertIs<KeyStoreRead.Value>(store.readState(IDENTITY)).value)

        namespace = VaultNamespace(OWNER_B, INSTALLATION)
        assertEquals(OTHER_VALUE, assertIs<KeyStoreRead.Value>(store.readState(IDENTITY)).value)
    }

    private class Journal : MigrationJournal {

        private val markers = mutableMapOf<String, MigrationMarker>()

        override suspend fun marker(name: String): MigrationMarker? = markers[name]

        override suspend fun mark(name: String, marker: MigrationMarker) {
            markers[name] = marker
        }
    }

    private companion object {
        const val IDENTITY = "e2ee_identity"
        const val VALUE = "identity-of-a"
        const val OTHER_VALUE = "identity-of-b"
        const val OWNER_A = "owner-a"
        const val OWNER_B = "owner-b"
        const val INSTALLATION = "install-1"
    }
}
