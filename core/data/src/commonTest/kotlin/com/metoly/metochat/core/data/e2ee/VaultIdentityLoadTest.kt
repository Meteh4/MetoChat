package com.metoly.metochat.core.data.e2ee

// The types under test are public, so this lives where the rest of the vault tests are and needs no test task of its own in another module.
import com.metoly.metochat.core.crypto.CryptoPlatform
import com.metoly.metochat.core.crypto.IdentityLoad
import com.metoly.metochat.core.crypto.InMemoryCryptoKeyStore
import com.metoly.metochat.core.crypto.KeyStoreRead
import com.metoly.metochat.core.crypto.KeyStoreUnreadable
import com.metoly.metochat.core.crypto.StatefulCryptoKeyStore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * P01-012's read half: a device that is merely locked must not be handed a new identity.
 *
 * The old path answered `null` for both "no identity" and "cannot read the identity", and then did the only thing `null` allows — created one. Each case below is one
 * of those two meanings, made distinguishable.
 */
class VaultIdentityLoadTest {

    @Test
    fun anAbsentIdentityIsCreatedAndSealedThroughTheStatefulWrite() = runTest {
        val store = StatefulFake()

        val loaded = assertIs<IdentityLoad.Loaded>(CryptoPlatform(store).ensureIdentityOrRefuse())

        assertEquals(1, store.writes, "a fresh install writes exactly one identity")
        assertTrue(loaded.identity.publicKey.isNotBlank())
    }

    @Test
    fun aLockedStoreRefusesWithoutCreatingAnything() = runTest {
        val store = StatefulFake(state = KeyStoreRead.Unreadable(KeyStoreUnreadable.Locked))
        val platform = CryptoPlatform(store)

        assertEquals(IdentityLoad.Refused(KeyStoreUnreadable.Locked), platform.ensureIdentityOrRefuse())
        assertEquals(0, store.writes, "the key that seals the history must survive a lock screen")
        // The refusal is not cached into existence either: a second call asks the store again and still refuses.
        assertEquals(IdentityLoad.Refused(KeyStoreUnreadable.Locked), platform.ensureIdentityOrRefuse())
        assertEquals(0, store.writes)
    }

    @Test
    fun aCorruptRecordIsNotAFreshInstall() = runTest {
        val store = StatefulFake(stored = "this is not a device identity")

        assertEquals(IdentityLoad.Refused(KeyStoreUnreadable.Corrupt), CryptoPlatform(store).ensureIdentityOrRefuse())
        assertEquals(0, store.writes, "an unreadable identity is repaired by the user, never by the app overwriting it")
    }

    @Test
    fun aStoredIdentityIsLoadedAndNotRewritten() = runTest {
        val (json, expected) = aStoredIdentity()
        val store = StatefulFake(stored = json)

        val loaded = assertIs<IdentityLoad.Loaded>(CryptoPlatform(store).ensureIdentityOrRefuse())

        assertEquals(expected, loaded.identity.publicKey)
        assertEquals(0, store.writes)
    }

    @Test
    fun aStoreWithoutStatesKeepsTheOldBehaviour() = runTest {
        val platform = CryptoPlatform(InMemoryCryptoKeyStore())

        val loaded = assertIs<IdentityLoad.Loaded>(platform.ensureIdentityOrRefuse())

        assertTrue(loaded.identity.publicKey.isNotBlank(), "a plain store can only say \"nothing\", and that is still a fresh install")
    }

    /** A real identity written by a real platform, read back as the JSON a state-aware store would hold. */
    private suspend fun aStoredIdentity(): Pair<String, String> {
        val seed = InMemoryCryptoKeyStore()
        val identity = CryptoPlatform(seed).ensureIdentity()
        return requireNotNull(seed.read(IDENTITY_NAME)) to identity.publicKey
    }

    private class StatefulFake(
        var stored: String? = null,
        var state: KeyStoreRead? = null,
    ) : StatefulCryptoKeyStore {

        var writes = 0

        override suspend fun read(name: String): String? = when (val result = readState(name)) {
            is KeyStoreRead.Value -> result.value
            else -> null
        }

        override suspend fun write(name: String, value: String) {
            writeState(name, value)
        }

        override suspend fun readState(name: String): KeyStoreRead {
            state?.let { return it }
            val value = stored ?: return KeyStoreRead.Absent
            return KeyStoreRead.Value(value)
        }

        override suspend fun writeState(name: String, value: String) {
            writes++
            stored = value
            state = null
        }

        override suspend fun delete(name: String) {
            stored = null
        }
    }

    private companion object {
        /** The name `CryptoPlatform` uses for the identity; spelled here because the constant is private to it. */
        const val IDENTITY_NAME = "e2ee_identity"
    }
}
