@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/**
 * One owner cannot address another owner's namespace (P01-005).
 *
 * The names the vault actually stores are visible to the test, because the property under test is precisely about those names.
 */
class OwnerBoundVaultTest {

    private val inner = RecordingVault()

    @Test
    fun twoOwnersWithTheSameSecretNameDoNotSeeEachOther() = runTest {
        val first = OwnerBoundVault(inner) { VaultNamespace("owner-1", "device-a") }
        val second = OwnerBoundVault(inner) { VaultNamespace("owner-2", "device-a") }

        first.write(NAME, SecretMaterial(byteArrayOf(1)))
        second.write(NAME, SecretMaterial(byteArrayOf(2)))

        assertEquals(2, inner.writes.size, "the two owners' secrets shared one entry: ${inner.writes}")
        assertEquals(1, assertIs<ProtectedSecretRead.Available>(first.read(NAME)).material.bytes().first().toInt())
        assertEquals(2, assertIs<ProtectedSecretRead.Available>(second.read(NAME)).material.bytes().first().toInt())
        assertTrue(
            inner.writes.all { it.startsWith("vault/") },
            "a secret was stored outside a namespace: ${inner.writes}",
        )
    }

    @Test
    fun signingOutStopsAnsweringAbsentAndAnswersOwnerMismatch() = runTest {
        var owner: VaultNamespace? = VaultNamespace("owner-1", "device-a")
        val vault = OwnerBoundVault(inner) { owner }
        vault.write(NAME, SecretMaterial(byteArrayOf(1)))

        owner = null

        assertEquals(ProtectedSecretRead.Failed(VaultState.OwnerMismatch), vault.read(NAME))
        assertEquals(ProtectedSecretWrite.Refused(VaultState.OwnerMismatch), vault.write(NAME, SecretMaterial(byteArrayOf(2))))
        assertEquals(1, inner.writes.size, "a signed-out write still reached the vault: ${inner.writes}")
    }

    @Test
    fun anAccountSwitchChangesTheNamespaceWithoutRebuildingTheVault() = runTest {
        var owner: VaultNamespace? = VaultNamespace("owner-1", "device-a")
        val vault = OwnerBoundVault(inner) { owner }
        vault.write(NAME, SecretMaterial(byteArrayOf(1)))

        owner = VaultNamespace("owner-2", "device-a")

        assertEquals(ProtectedSecretRead.Absent, vault.read(NAME), "the previous owner's secret was still addressable")
    }

    @Test
    fun anotherInstallationCannotAddressTheSameSecret() = runTest {
        val here = OwnerBoundVault(inner) { VaultNamespace("owner-1", "device-a") }
        val elsewhere = OwnerBoundVault(inner) { VaultNamespace("owner-1", "device-b") }
        here.write(NAME, SecretMaterial(byteArrayOf(1)))

        assertEquals(ProtectedSecretRead.Absent, elsewhere.read(NAME))
    }

    @Test
    fun aNameThatTriesToCrossTheBoundaryIsRefusedBeforeTheVaultIsReached() = runTest {
        val vault = OwnerBoundVault(inner) { VaultNamespace("owner-1", "device-a") }

        val read = runCatching { vault.read("../owner-2/device-a/secret") }
        val write = runCatching { vault.write("a%2Fb", SecretMaterial(byteArrayOf(1))) }

        assertTrue(read.exceptionOrNull() is IllegalArgumentException, "a climbing name was answered instead of refused: $read")
        assertTrue(write.exceptionOrNull() is IllegalArgumentException, "an escaped name was answered instead of refused: $write")
        assertTrue(inner.writes.isEmpty(), "a boundary-crossing name reached the vault: ${inner.writes}")
    }

    @Test
    fun separatorsInsideAnOwnerCannotMakeTwoNamespacesCollide() = runTest {
        // Without escaping, owner "a" + installation "b/c" and owner "a/b" + installation "c" would build the same prefix.
        val first = VaultNamespace("a", "b/c")
        val second = VaultNamespace("a/b", "c")

        assertTrue(first.prefix != second.prefix, "two namespaces share a prefix: ${first.prefix} == ${second.prefix}")
        assertTrue(VaultNamespace("a%b", "c").prefix != VaultNamespace("a", "b%c").prefix, "an escaped percent made two namespaces collide")
    }

    @Test
    fun deleteIsNamespacedToo() = runTest {
        val vault = OwnerBoundVault(inner) { VaultNamespace("owner-1", "device-a") }
        val other = OwnerBoundVault(inner) { VaultNamespace("owner-2", "device-a") }
        vault.write(NAME, SecretMaterial(byteArrayOf(1)))
        other.write(NAME, SecretMaterial(byteArrayOf(2)))

        vault.delete(NAME)

        assertEquals(ProtectedSecretRead.Absent, vault.read(NAME))
        assertIs<ProtectedSecretRead.Available>(other.read(NAME))
    }

    private companion object {
        const val NAME = "record-master-key"
    }
}

/** A vault that keeps every name it was given, so a test can see where the namespace ended and the name began. */
private class RecordingVault : ProtectedSecretVault {

    private val entries = mutableMapOf<String, SecretMaterial>()
    val writes: MutableList<String> = mutableListOf()

    override suspend fun read(name: String): ProtectedSecretRead =
        entries[name]?.let { ProtectedSecretRead.Available(it) } ?: ProtectedSecretRead.Absent

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        writes += name
        entries[name] = material
        return ProtectedSecretWrite.Stored
    }

    override suspend fun delete(name: String) {
        entries.remove(name)
    }
}
