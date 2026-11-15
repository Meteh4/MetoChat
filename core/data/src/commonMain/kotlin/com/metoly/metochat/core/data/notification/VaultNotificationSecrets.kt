@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.crypto.CryptoKeyStore
import com.metoly.metochat.core.crypto.IDENTITY_KEY_NAME
import com.metoly.metochat.core.crypto.TRUSTED_DEVICES_KEY_NAME
import com.metoly.metochat.core.data.e2ee.GROUP_SECRET_PREFIXES
import com.metoly.metochat.core.data.e2ee.ManifestVaultEraser
import com.metoly.metochat.core.data.e2ee.MetadataCryptoKeyStore
import com.metoly.metochat.core.database.dao.MetadataDao
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest

/**
 * The vault-held key material the iOS notification extension is allowed to hold, read through the
 * same store that sealed it.
 *
 * Why this exists at all. [com.metoly.metochat.core.data.e2ee.VaultCryptoKeyStore] seals the identity
 * key, the trusted-device keys and both group secret classes, and a sealed `writeState` goes to the
 * vault **only** — the plaintext `crypto:` row is a migration source, never a second copy, and
 * `delete` clears both sides (P01-014, P01-019). The snapshot publisher built its `secrets` map by
 * scanning `crypto:`-prefixed metadata rows, so on an install where those classes were first written
 * after the sealing landed, the scan finds nothing, the `crypto:e2ee_identity` precondition fails, and
 * the publisher refuses to publish — which is the right *safety* answer and a silent availability bug:
 * E2EE notification previews go dead on iOS. Reading the manifest is what makes the map fillable
 * again without re-introducing a plaintext copy (AUDIT-306).
 *
 * Two properties the callers depend on:
 *
 *  * Only the classes the extension may see are ever **read**. A name outside them is not filtered out
 *    of the result, it is never asked for: the manifest is the account's whole sealed inventory and it
 *    includes secrets that must not leave the app process, such as the record master key.
 *  * A name that reads back as nothing is **omitted**, not emitted as an empty string, so a locked or
 *    corrupt vault cannot look like "the key is empty" to the extension.
 *
 * Reactivity. The manifest row is re-written on **every** sealed write, not only when a name is new
 * (`recordVaultName`, AUDIT-310), so rotating a secret under an already-listed name — a contact re-key
 * updates `group-member-key:$groupId:$memberId` in place, since that name carries no identity-key segment —
 * invalidates this flow and re-publishes the snapshot instead of leaving the extension on the previous pin.
 * The content of the row is byte-identical in that case, which is what makes the touch safe for the erase
 * path that also parses it.
 */
internal class VaultNotificationSecrets(

    private val metadata: MetadataDao,
    private val keyStore: CryptoKeyStore,
) {

    /** The snapshot keys, named exactly as the plaintext rows used to be named, so the extension is unchanged. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(ownerId: String): Flow<Map<String, String>> =
        metadata.observe(ManifestVaultEraser.manifestKey(ownerId))
            .mapLatest { manifest -> readFor(allowedNames(manifest)) }

    /**
     * The fixed names every account owns by construction, plus whatever the owner's manifest lists,
     * narrowed to the classes the extension may hold. The fixed pair is added rather than trusted to
     * the manifest because an installation that predates the manifest has none — and that pair is
     * precisely what the publisher's precondition asks for.
     */
    private fun allowedNames(manifest: String?): List<String> {
        val listed = manifest.orEmpty().split('\n').map(String::trim).filter(String::isNotEmpty)
        return buildList {
            add(IDENTITY_KEY_NAME)
            add(TRUSTED_DEVICES_KEY_NAME)
            addAll(listed)
        }
            .filter { it in IDENTITY_NAMES || GROUP_SECRET_PREFIXES.any { prefix -> it.startsWith(prefix) } }
            .distinct()
            .sorted()
    }

    private suspend fun readFor(names: List<String>): Map<String, String> {
        val values = LinkedHashMap<String, String>()
        for (name in names) {
            val value = keyStore.read(name) ?: continue
            values[MetadataCryptoKeyStore.PREFIX + name] = value
        }
        return values
    }

    private companion object {

        val IDENTITY_NAMES: Set<String> = setOf(IDENTITY_KEY_NAME, TRUSTED_DEVICES_KEY_NAME)
    }
}
