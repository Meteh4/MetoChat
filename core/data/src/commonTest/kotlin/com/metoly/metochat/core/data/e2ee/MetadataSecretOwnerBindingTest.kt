@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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
    fun theIdentityOfAnotherAccountDoesNotOpen() = runTest {
        store.writeState(IDENTITY, VALUE)
        namespace = VaultNamespace(OWNER_B, INSTALLATION)

        assertEquals(KeyStoreRead.Unreadable(KeyStoreUnreadable.Corrupt), store.readState(IDENTITY))
        assertNull(store.read(IDENTITY), "the old interface answers null; the state one is what says why")
        assertNull(plain.read(IDENTITY), "and nothing falls back to the plaintext store")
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
