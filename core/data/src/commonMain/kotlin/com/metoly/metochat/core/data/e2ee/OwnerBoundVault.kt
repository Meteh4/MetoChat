@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.e2ee

/**
 * The namespace a protected secret lives in: one **account** on one **installation** (P01-005, ADR 0066 §2).
 *
 * Both halves matter. The account half is what makes "sign out and sign in as somebody else" unable to reach the previous owner's secrets; the
 * installation half is what keeps a restored or copied vault from opening on another device. Neither is a name a caller chooses.
 */
internal data class VaultNamespace(val ownerId: String, val installationId: String) {

    init {
        require(ownerId.isNotBlank()) { "a vault namespace needs an owner" }
        require(installationId.isNotBlank()) { "a vault namespace needs an installation" }
    }

    /** Every secret name inside this namespace begins with this, and nothing outside it can produce the same prefix. */
    internal val prefix: String
        get() = "vault/" + escape(ownerId) + "/" + escape(installationId) + "/"

    /** `%` first, or the escapes themselves would be escaped twice. */
    private fun escape(part: String): String = part.replace("%", "%25").replace("/", "%2F")
}

/**
 * A vault where every read and write is addressed **inside one owner's namespace** (P01-005).
 *
 * The property the acceptance names — *one owner cannot address another owner's protected namespace* — is made structural rather than
 * agreed: callers name a secret, never a namespace, and this decorator supplies the namespace from the signed-in account. A name that tries to
 * cross the boundary (a separator, an escape) is refused **before the vault is reached**, so there is no string a caller can type to read
 * somebody else's secret.
 *
 * The namespace is read through a lambda rather than a constructor argument because an account switches without the vault being rebuilt: after
 * the switch every name resolves inside the new owner's namespace, and the previous owner's secrets are unreachable by construction.
 */
internal class OwnerBoundVault(
    private val inner: ProtectedSecretVault,
    private val namespace: suspend () -> VaultNamespace?,
) : ProtectedSecretVault {

    /**
     * Reads [name] in the current owner's namespace.
     *
     * With **no** signed-in owner the answer is [ProtectedSecretRead.Failed] with [VaultState.OwnerMismatch] rather than
     * [ProtectedSecretRead.Absent]: "nothing here yet" would invite a caller to create an identity for nobody, which is exactly the silent
     * regeneration ADR 0066 §4 forbids.
     */
    override suspend fun read(name: String): ProtectedSecretRead {
        val prefix = prefixOrFail(name) ?: return ProtectedSecretRead.Failed(VaultState.OwnerMismatch)
        return inner.read(prefix + name)
    }

    override suspend fun write(name: String, material: SecretMaterial): ProtectedSecretWrite {
        val prefix = prefixOrFail(name) ?: return ProtectedSecretWrite.Refused(VaultState.OwnerMismatch)
        return inner.write(prefix + name, material)
    }

    override suspend fun delete(name: String) {
        val prefix = prefixOrFail(name) ?: return
        inner.delete(prefix + name)
    }

    private suspend fun prefixOrFail(name: String): String? {
        require('/' !in name && '%' !in name) {
            "a secret name cannot cross a vault namespace: $name"
        }
        return namespace()?.prefix
    }
}
