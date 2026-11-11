@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * The fail-closed half of the vault (P01-008): what an unavailable vault means for identity.
 *
 * Every case asks the same question — may this situation create one — and the interesting ones are all `false`.
 */
class VaultAccessPolicyTest {

    @Test
    fun aSignedInOwnerWithAnEmptyVaultMayCreateAnIdentity() = runTest {
        val policy = policy(vault = EmptyVault())

        assertEquals(VaultAvailability.NotProvisioned, policy.availability())
        assertTrue(policy.mayCreateIdentity(), "the only state in which creating an identity is legitimate was refused")
    }

    @Test
    fun aLockedVaultMustNotCreateOneBecauseItIsNotAnEmptyOne() = runTest {
        val policy = policy(vault = RefusingVault(VaultState.Locked))

        assertEquals(VaultAvailability.Locked, policy.availability())
        assertFalse(policy.mayCreateIdentity(), "a locked vault read as first run, which regenerates the identity and orphans every message")
    }

    @Test
    fun anUnavailableVaultMustNotCreateOne() = runTest {
        val policy = policy(vault = RefusingVault(VaultState.Unavailable))

        assertEquals(VaultAvailability.Unavailable, policy.availability())
        assertFalse(policy.mayCreateIdentity())
    }

    @Test
    fun aCorruptVaultMustNotCreateOne() = runTest {
        val policy = policy(vault = RefusingVault(VaultState.Corrupt))

        assertEquals(VaultAvailability.Corrupt, policy.availability())
        assertFalse(policy.mayCreateIdentity(), "corruption was treated as a reason to start over")
    }

    @Test
    fun withoutASignedInOwnerNothingIsCreatedAndNothingIsClaimed() = runTest {
        val policy = VaultAccessPolicy(EmptyVault()) { null }

        assertEquals(VaultAvailability.NoOwner, policy.availability())
        assertFalse(policy.mayCreateIdentity())
    }

    @Test
    fun anOwnerWithAnExistingMasterKeyHasNothingToCreate() = runTest {
        val vault = ReadyVault()
        val policy = policy(vault = vault)

        assertEquals(VaultAvailability.Ready, policy.availability())
        assertFalse(policy.mayCreateIdentity())
        assertEquals(0, vault.writes, "asking about availability wrote to the vault")
    }

    private fun policy(vault: ProtectedSecretVault) =
        VaultAccessPolicy(vault) { VaultNamespace("owner-1", "device-a") }
}

/** A vault with no master key stored and no failures. */
private class EmptyVault : ProtectedSecretVault {
    override suspend fun read(name: String): ProtectedSecretRead = ProtectedSecretRead.Absent
    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite = ProtectedSecretWrite.Stored
    override suspend fun delete(name: String) = Unit
}

/** A vault holding a readable master key. */
private class ReadyVault : ProtectedSecretVault {
    var writes: Int = 0
        private set

    override suspend fun read(name: String): ProtectedSecretRead =
        ProtectedSecretRead.Available(SecretMaterial(ByteArray(32) { 1 }))

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        writes++
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) = Unit
}

/** A vault answering every read with one failure state. */
private class RefusingVault(private val state: VaultState) : ProtectedSecretVault {
    override suspend fun read(name: String): ProtectedSecretRead = ProtectedSecretRead.Failed(state)
    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite = ProtectedSecretWrite.Refused(state)
    override suspend fun delete(name: String) = Unit
}
