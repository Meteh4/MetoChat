@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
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
                    metadata.observeByPrefix("crypto:"),
                    metadata.observeByPrefix("e2ee_peer_key:"),
                    metadata.observeByPrefix("e2ee_peer_account:"),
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
                            entries["crypto:e2ee_identity"] == null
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
                            secrets = entries.mapNotNull { (name, value) ->
                                when {
                                    name == "crypto:e2ee_identity" || name == "crypto:e2ee_trusted_devices" ||
                                        name.startsWith("crypto:group-member-key:") ||
                                        name.startsWith("e2ee_peer_key:") || name.startsWith("e2ee_peer_account:") -> name to value
                                    name.startsWith("crypto:group-sender-key:v1:") ->
                                        sanitizeGroupSession(value)?.let { name to it }
                                    else -> null
                                }
                            }.toMap(),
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

    /** The extension verifies with the signing PUBLIC key; it must never receive the private one. */
    private fun sanitizeGroupSession(value: String): String? {
        val fields = value.split('|').toMutableList()
        if (fields.firstOrNull() != "v1" || (fields.size - 1) % 4 != 0) return null
        for (index in 4 until fields.size step 4) fields[index] = ""
        return fields.joinToString("|")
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
