@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The shape of the protected-secret boundary (P01-002): the failure model ADR 0066 §4 fixes, and the two properties the acceptance
 * names — every outcome is representable, and nothing ends up in plaintext when the vault says no.
 *
 * There is no platform here on purpose. What these cases prove is the contract the Keystore (P01-003) and Keychain (P01-004)
 * implementations must satisfy, not the vault's own behaviour on a device.
 */
class ProtectedSecretVaultTest {

    @Test
    fun everyOutcomeTheAdrRequiresIsRepresentable() = runTest {
        val vault = FakeProtectedSecretVault()

        val stored = vault.read("identity-key")
        assertEquals(ProtectedSecretRead.Absent, stored, "an unwritten name did not read as Absent: $stored")

        vault.accept("identity-key", SecretMaterial(byteArrayOf(1, 2, 3)))
        val available = vault.read("identity-key")
        assertEquals(3, assertIs<ProtectedSecretRead.Available>(available).material.bytes().size)

        for (state in VaultState.entries) {
            vault.state = state
            val failed = vault.read("identity-key")
            assertEquals(state, assertIs<ProtectedSecretRead.Failed>(failed).state, "a $state vault reported $failed")
        }
        assertEquals(
            setOf(VaultState.Locked, VaultState.Unavailable, VaultState.Corrupt, VaultState.OwnerMismatch),
            VaultState.entries.toSet(),
            "the four states ADR 0066 §4 requires are not the four states this enum has",
        )
    }

    @Test
    fun aLockedVaultIsAStateRatherThanAnException() = runTest {
        // ADR 0066 §4: locked is normal and recoverable, so it must be an answer a caller can explain — not a throw it can only catch.
        val vault = FakeProtectedSecretVault(state = VaultState.Locked)

        val first = vault.read("identity-key")
        val again = vault.read("identity-key")

        assertEquals(VaultState.Locked, assertIs<ProtectedSecretRead.Failed>(first).state)
        assertEquals(first, again, "a locked vault answered differently on the second read: $again")
        assertTrue(
            VaultState.Locked != VaultState.Unavailable && VaultState.Locked != VaultState.Corrupt,
            "a locked device is not a missing or a corrupt one: they are three different conversations with the user",
        )
    }

    @Test
    fun aRefusedWriteLeavesTheValueNowhere() = runTest {
        // The acceptance's second half, behaviourally: refuse, and show that nothing was kept. A plaintext fallback would show up here
        // as a value that survived the refusal.
        for (state in VaultState.entries) {
            val vault = FakeProtectedSecretVault(state = state)
            val material = SecretMaterial(byteArrayOf(9, 9, 9))

            val refused = vault.write("recovery-secret", material)
            assertEquals(state, assertIs<ProtectedSecretWrite.Refused>(refused).state, "a $state vault answered $refused")
            assertEquals(0, vault.writes, "a $state vault stored a value it should have refused")

            vault.state = null
            assertEquals(
                ProtectedSecretRead.Absent,
                vault.read("recovery-secret"),
                "a value written into a $state vault came back once the vault was usable: it had been kept somewhere else",
            )
        }
    }

    @Test
    fun nothingStoredIsAbsentAndNotAFailure() = runTest {
        val vault = FakeProtectedSecretVault()

        val read = vault.read("never-written")

        assertEquals(ProtectedSecretRead.Absent, read)
        assertTrue(read !is ProtectedSecretRead.Failed, "an unwritten name was reported as a vault failure")
    }

    @Test
    fun secretMaterialDoesNotPrintItself() = runTest {
        // "AB" is printable, so a leak would be visible in the assertion rather than argued from a byte count.
        val material = SecretMaterial(byteArrayOf(0x41, 0x42))

        assertEquals("SecretMaterial(redacted)", material.toString())
        assertTrue("AB" !in material.toString(), "the material printed itself: $material")
        assertTrue(
            "AB" !in listOf(material).toString(),
            "the material printed itself inside a container: ${listOf(material)}",
        )
        assertEquals(listOf(0x41, 0x42), material.bytes().map { it.toInt() and 0xFF }, "the material is not readable through bytes()")
    }

    @Test
    fun wipingLeavesNothingToRead() = runTest {
        val material = SecretMaterial(byteArrayOf(5, 6, 7))

        material.wipe()

        assertTrue(material.bytes().all { it == 0.toByte() }, "wipe left material behind: ${material.bytes().toList()}")
    }

    @Test
    fun aCallerCannotMutateWhatTheVaultHolds() = runTest {
        val material = SecretMaterial(byteArrayOf(1, 2, 3))

        material.bytes()[0] = 42

        assertEquals(1, material.bytes()[0].toInt(), "a copy of the material changed the material itself")
    }
}

/**
 * A vault whose answer the test sets. It keeps material in memory and never invents any: the point of these cases is the contract, not
 * the storage.
 */
private class FakeProtectedSecretVault(
    var state: VaultState? = null,
) : ProtectedSecretVault {

    private val stored = mutableMapOf<String, SecretMaterial>()

    var writes: Int = 0
        private set

    fun accept(name: String, material: SecretMaterial) {
        stored[name] = material
        writes++
    }

    override suspend fun read(name: String): ProtectedSecretRead {
        state?.let { return ProtectedSecretRead.Failed(it) }
        return stored[name]?.let { ProtectedSecretRead.Available(it) } ?: ProtectedSecretRead.Absent
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        state?.let { return ProtectedSecretWrite.Refused(it) }
        accept(name, material)
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) {
        stored.remove(name)
    }
}
