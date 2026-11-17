@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.e2ee.E2eeKeyManager
import com.metoly.metochat.core.data.e2ee.MetadataCryptoKeyStore
import com.metoly.metochat.core.data.local.LocalDataOwner
import com.metoly.metochat.core.database.dao.MetadataDao
import com.metoly.metochat.core.domain.notification.repository.NotificationRepository
import com.metoly.metochat.core.model.notification.NotificationPreferences
import com.metoly.metochat.core.network.NotificationProject
import io.github.jan.supabase.auth.Auth
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Publishes ONLY the recipient's locally pinned keys and current session to a separate iOS
 * Keychain access group. The service extension can authenticate a pushed ciphertext while the app
 * is closed; WidgetKit and the App Group container cannot access this identity. Sign-out and an
 * account switch remove the snapshot before another account becomes the local data owner.
 */
internal class IosNotificationSnapshotPublisher(
    private val bridge: IosNotificationSnapshotBridge,
    private val owner: LocalDataOwner,
    private val metadata: MetadataDao,
    private val sealedSecrets: VaultNotificationSecrets,
    private val preferences: NotificationRepository,
    private val auth: Auth,
    applicationScope: CoroutineScope,
) {
    private val json = Json { encodeDefaults = true }

    init {
        applicationScope.launch {
            owner.userId.collectLatest { userId ->
                if (!bridge.forgetSnapshot() || userId == null) return@collectLatest
                // The four sealed classes no longer live in the plaintext table (AUDIT-306), so they are read
                // through the vault; the `crypto:` scan stays for an install that still has legacy rows and for
                // whatever else the metadata table holds. Sealed values win where both exist, and the filter
                // below is unchanged, so the extension still sees exactly the classes it was promised.
                val keys = combine(
                    sealedSecrets.observe(userId),
                    metadata.observeByPrefix(MetadataCryptoKeyStore.PREFIX),
                    metadata.observeByPrefix(E2eeKeyManager.PEER_KEY_PREFIX),
                    metadata.observeByPrefix(E2eeKeyManager.PEER_ACCOUNT_PREFIX),
                ) { sealed, secrets, pins, accounts ->
                    (secrets + pins + accounts).associate { it.name to it.value } + sealed
                }
                val session = combine(
                    metadata.observe("e2ee_owner"),
                    auth.sessionStatus,
                    preferences.observePreferences().onStart {
                        emit(AppResult.Success(NotificationPreferences.Default))
                    },
                ) { identityOwner, _, _ -> identityOwner to auth.currentSessionOrNull()?.accessToken }
                combine(keys, session) { entries, (identityOwner, token) -> Triple(entries, identityOwner, token) }
                    .collectLatest { (entries, identityOwner, token) ->
                        // Invalidate the old snapshot before a network preference check or key
                        // change. A just-disabled preview must not remain decryptable in a race.
                        if (!bridge.forgetSnapshot()) return@collectLatest
                        if (identityOwner != userId || token.isNullOrBlank() || !NotificationProject.isConfigured ||
                            entries[IDENTITY_ROW] == null
                        ) {
                            bridge.forgetSnapshot()
                            return@collectLatest
                        }
                        // The initial in-memory preference is always "on". Require a fresh answer
                        // before allowing the extension to reveal anything on a locked screen.
                        val allowed = withTimeoutOrNull(2.seconds) { preferences.confirmedPreferences()?.previewEnabled } == true
                        if (!allowed) {
                            bridge.forgetSnapshot()
                            return@collectLatest
                        }
                        val snapshot = Snapshot(
                            userId = userId,
                            accessToken = token,
                            projectUrl = NotificationProject.url,
                            publishableKey = NotificationProject.publishableKey,
                            // The allow-list and the private-field blanking are one function in commonMain, where a host
                            // test can reach them: `core:data` has no `iosTest` source set, which is how AUDIT-306 stayed
                            // invisible. Same rule, same keys, now checkable.
                            secrets = selectNotificationSnapshotSecrets(entries),
                        )
                        val encoded = json.encodeToString(Snapshot.serializer(), snapshot)
                        currentCoroutineContext().ensureActive()
                        if (encoded.encodeToByteArray().size > MAX_SNAPSHOT_BYTES || !bridge.publishSnapshot(encoded)) {
                            bridge.forgetSnapshot()
                        }
                    }
            }
        }
    }

    @Serializable
    private data class Snapshot(
        val userId: String,
        val accessToken: String,
        val projectUrl: String,
        val publishableKey: String,
        val secrets: Map<String, String>,
    )

    private companion object {
        const val MAX_SNAPSHOT_BYTES = 256 * 1024
    }
}
