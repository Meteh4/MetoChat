@file:Suppress("RedundantSuppression", "SpellCheckingInspection")

package com.metoly.metochat.core.data.notification

import com.metoly.metochat.core.common.AppResult
import com.metoly.metochat.core.data.local.LocalDataOwner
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
 * Publishes the recipient's current session and project settings to a Keychain access group shared
 * with the iOS Notification Service Extension, so the extension can fetch a pushed photo while the
 * app is closed. WidgetKit and the App Group container cannot access this snapshot. Sign-out and
 * an account switch remove it before another account becomes the local data owner.
 */
internal class IosNotificationSnapshotPublisher(
    private val bridge: IosNotificationSnapshotBridge,
    private val owner: LocalDataOwner,
    private val preferences: NotificationRepository,
    private val auth: Auth,
    applicationScope: CoroutineScope,
) {
    private val json = Json { encodeDefaults = true }

    init {
        applicationScope.launch {
            owner.userId.collectLatest { userId ->
                if (!bridge.forgetSnapshot() || userId == null) return@collectLatest
                combine(
                    auth.sessionStatus,
                    preferences.observePreferences().onStart {
                        emit(AppResult.Success(NotificationPreferences.Default))
                    },
                ) { _, _ -> auth.currentSessionOrNull()?.accessToken }
                    .collectLatest { token ->
                        // Invalidate the old snapshot before a network preference check.
                        // A just-disabled preview must not remain available in a race.
                        if (!bridge.forgetSnapshot()) return@collectLatest
                        if (token.isNullOrBlank() || !NotificationProject.isConfigured) {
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
    )

    private companion object {
        const val MAX_SNAPSHOT_BYTES = 256 * 1024
    }
}
