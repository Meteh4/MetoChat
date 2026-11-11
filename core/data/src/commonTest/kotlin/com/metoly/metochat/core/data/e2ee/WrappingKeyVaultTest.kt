@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The data-layer half of P01-003: everything that decides what a wrapping-key failure *means*, tested without a device.
 *
 * The provider here is a fake on purpose. What the real Keystore must add is non-exportability (P01-003 on a device); what this proves is that a
 * locked or corrupt key never becomes a plaintext write, and that the store only ever holds wrapped bytes.
 */
class WrappingKeyVaultTest {

    private val store = InMemoryCiphertextStore()

    @Test
    fun aSecretSurvivesAWrapAndAnUnwrap() = runTest {
        val vault = WrappingKeyVault(FakeWrappingKey(), store)

        assertEquals(ProtectedSecretWrite.Stored, vault.write(NAME, SecretMaterial(MATERIAL)))
        val read = vault.read(NAME)

        assertEquals(MATERIAL.toList(), assertIs<ProtectedSecretRead.Available>(read).material.bytes().toList())
    }

    @Test
    fun theStoreNeverHoldsThePlaintext() = runTest {
        val vault = WrappingKeyVault(FakeWrappingKey(), store)

        vault.write(NAME, SecretMaterial(MATERIAL))

        val stored = store.entries.getValue(NAME)
        assertTrue(
            stored.toList().windowed(MATERIAL.size).none { it == MATERIAL.toList() },
            "the stored bytes contain the plaintext: ${stored.toList()}",
        )
    }

    @Test
    fun aLockedDeviceRefusesBothDirectionsAndStoresNothing() = runTest {
        WrappingKeyVault(FakeWrappingKey(), store).write(NAME, SecretMaterial(MATERIAL))
        val locked = WrappingKeyVault(FakeWrappingKey(state = VaultState.Locked), store)

        assertEquals(VaultState.Locked, stateOf(locked.read(NAME)))
        assertEquals(ProtectedSecretWrite.Refused(VaultState.Locked), locked.write("second", SecretMaterial(MATERIAL)))
        assertEquals(1, store.entries.size, "a locked device wrote something to the store: ${store.entries.keys}")
    }

    @Test
    fun anEmptyStoreOnALockedDeviceIsLockedRatherThanAbsent() = runTest {
        // The reading that starts a new identity: a device that cannot be unlocked yet looked like one that has never been set up.
        val locked = WrappingKeyVault(FakeWrappingKey(state = VaultState.Locked), store)

        assertEquals(VaultState.Locked, stateOf(locked.read(NAME)))
    }

    @Test
    fun anUnwrappableEntryIsReportedAsCorruptRatherThanEmpty() = runTest {
        store.entries[NAME] = byteArrayOf(9, 9, 9)
        val vault = WrappingKeyVault(FakeWrappingKey(unwrapFails = true), store)

        assertEquals(VaultState.Corrupt, stateOf(vault.read(NAME)))
    }

    @Test
    fun anUnwrittenNameIsAbsentWhenTheKeyIsUsable() = runTest {
        val provider = FakeWrappingKey()
        val vault = WrappingKeyVault(provider, store)

        assertEquals(ProtectedSecretRead.Absent, vault.read(NAME))
        assertEquals(1, provider.usabilityChecks, "the key's usability was not asked, so Absent could not be told apart from Locked")
        assertEquals(0, provider.unwraps, "the platform key was asked to unwrap a name that was never written")
    }

    @Test
    fun deleteTakesOneNameAndLeavesTheOthers() = runTest {
        val vault = WrappingKeyVault(FakeWrappingKey(), store)
        vault.write(NAME, SecretMaterial(MATERIAL))
        vault.write("other", SecretMaterial(byteArrayOf(4)))

        vault.delete(NAME)

        assertEquals(ProtectedSecretRead.Absent, vault.read(NAME))
        assertIs<ProtectedSecretRead.Available>(vault.read("other"))
    }

    /** Only the failure case carries a state, so a test that cares about the state asks for it. */
    private fun stateOf(read: ProtectedSecretRead): VaultState? = (read as? ProtectedSecretRead.Failed)?.state

    private companion object {
        const val NAME = "record-master-key"
        val MATERIAL = byteArrayOf(1, 2, 3, 4)
    }
}

/** A wrapping key that "encrypts" by prefixing a nonce byte and refuses when the test says so. */
private class FakeWrappingKey(
    private val state: VaultState? = null,
    private val unwrapFails: Boolean = false,
) : WrappingKeyProvider {

    var unwraps: Int = 0
        private set
    var usabilityChecks: Int = 0
        private set

    override fun usability(): VaultState? {
        usabilityChecks++
        return state
    }

    /**
     * Transforms rather than prefixes: a fake that prepended a nonce would leave the plaintext in the store and could not carry a claim about
     * its absence, which is half of what these cases are for.
     */
    override fun wrap(plaintext: ByteArray): WrappingResult =
        state?.let { WrappingResult.Failed(it) } ?: WrappingResult.Bytes(byteArrayOf(0x5A) + plaintext.map { (it.toInt() xor 0xAA).toByte() }.toByteArray())

    override fun unwrap(wrapped: ByteArray): WrappingResult {
        unwraps++
        state?.let { return WrappingResult.Failed(it) }
        if (unwrapFails || wrapped.size <= 1) return WrappingResult.Failed(VaultState.Corrupt)
        return WrappingResult.Bytes(wrapped.copyOfRange(1, wrapped.size).map { (it.toInt() xor 0xAA).toByte() }.toByteArray())
    }
}

private class InMemoryCiphertextStore : SecretCiphertextStore {
    val entries = mutableMapOf<String, ByteArray>()

    override suspend fun read(name: String): ByteArray? = entries[name]

    override suspend fun write(name: String, bytes: ByteArray) {
        entries[name] = bytes
    }

    override suspend fun delete(name: String) {
        entries.remove(name)
    }
}
